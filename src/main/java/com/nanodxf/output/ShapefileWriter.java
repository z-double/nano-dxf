package com.nanodxf.output;

import com.nanodxf.entity.CADEntity;
import org.locationtech.jts.geom.*;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;

/**
 * 将 {@link CADEntity} 列表序列化为 Shapefile 格式（纯 Java 实现，无额外依赖）。
 *
 * <p>输出文件组：
 * <ul>
 *   <li>{@code .shp} — 几何数据（点 / 折线 / 多边形）</li>
 *   <li>{@code .shx} — 几何索引</li>
 *   <li>{@code .dbf} — 属性数据（DBF III 格式）</li>
 *   <li>{@code .cpg} — DBF 字符编码声明（内容为 config.encoding，如 {@code GBK}、{@code UTF-8}）</li>
 *   <li>{@code .prj} — 坐标系 WKT（仅当 config.crs != null 时生成）</li>
 * </ul>
 *
 * <p>几何类型映射（按实体几何主体类型决定 Shapefile 类型，混合集合按主体类型处理）：
 * <ul>
 *   <li>{@link Point} → Shape Type 1（POINT）</li>
 *   <li>{@link LineString} / {@link MultiLineString} → Shape Type 3（POLYLINE）</li>
 *   <li>{@link Polygon} / {@link MultiPolygon} → Shape Type 5（POLYGON）</li>
 *   <li>几何为 null 或类型不匹配 → Null Shape（不丢弃记录，DBF 行保留）</li>
 *   <li>实体列表为空或所有几何为 null → Shape Type 0（NULL），不产生几何记录</li>
 * </ul>
 *
 * <p>DBF 属性字段：LAYER(C64)、ETYPE(C16)、TEXT(C254)、FEAT_CODE(C32)、
 * FEAT_TYPE(C64)、COLOR(N4)、ELEVATION(N{len}.{dp})，其中 len/dp 由
 * {@link ShapefileWriteConfig#getCoordinateDecimalPlaces()} 决定（默认 N10.4）。
 * v1.10.0 起可通过 {@link ShapefileWriteConfig.Builder#fields(ShapefileField...)}
 * 追加自定义列（属性键 / ATTRIB tag / 日期 / 数值）。
 *
 * <p>.prj 坐标系写出规则（优先级从高到低）：
 * <ol>
 *   <li>若 {@code config.crs} 以 {@code GEOGCS[}、{@code PROJCS[}、{@code COMPD_CS[} 开头，
 *       直接写入（用户自行提供 WKT）</li>
 *   <li>若 {@code config.crs} 为内置 EPSG 代号（如 {@code EPSG:4326}、{@code EPSG:4490}），
 *       写出完整 WKT</li>
 *   <li>其余情况写出注释行（{@code # CRS: ...}），标识坐标系但不能被 GIS 工具自动解析</li>
 * </ol>
 *
 * <pre>{@code
 * ShapefileWriteConfig cfg = ShapefileWriteConfig.builder()
 *     .crs("EPSG:4490")
 *     .encoding("GBK")
 *     .build();
 * new ShapefileWriter(cfg).write(entities, Paths.get("output.shp"));
 *
 * // v1.10.0 一站式便捷入口
 * ShapefileWriter.write(entities, Paths.get("output.shp"), cfg);               // 静态带配置
 * ShapefileWriter.writeByLayer(entities, Paths.get("outDir"), cfg);            // 每图层一组 .shp
 * ShapefileWriter.writeGeometries(polys, Paths.get("poly.shp"), "地块");       // JTS 几何直接写
 * }</pre>
 */
public class ShapefileWriter {

    // Shape types — 2D
    private static final int SHP_NULL     = 0;
    private static final int SHP_POINT    = 1;
    private static final int SHP_POLYLINE = 3;
    private static final int SHP_POLYGON  = 5;
    // Shape types — 3D (Z)
    private static final int SHP_POINTZ    = 11;
    private static final int SHP_POLYLINEZ = 13;
    private static final int SHP_POLYGONZ  = 15;

    private final ShapefileWriteConfig config;

    public ShapefileWriter() { this(ShapefileWriteConfig.defaults()); }
    public ShapefileWriter(ShapefileWriteConfig config) { this.config = config; }

    /**
     * 写出实体列表到 Shapefile 文件组。
     * 输出 {@code path} 同目录下：{@code name.shp}、{@code name.shx}、{@code name.dbf}、{@code name.prj}。
     *
     * @param entities 实体列表（几何为 null 的实体以 Null Shape 写出，DBF 行保留）
     * @param path     输出路径（扩展名应为 {@code .shp}，也可无扩展名）
     */
    public void write(List<CADEntity> entities, Path path) throws IOException {
        Objects.requireNonNull(entities, "entities must not be null");
        Objects.requireNonNull(path,     "path must not be null");

        Path base = stripExtension(path);

        // 决定是否使用 Z 变体
        boolean useZ = switch (config.getDimension()) {
            case XY   -> false;
            case XYZ  -> true;
            case AUTO -> hasZData(entities);
        };

        int shapeType = detectDominantShapeType(entities, useZ);

        // 收集每个记录的 SHP 内容（bytes）
        List<byte[]> shpRecords = new ArrayList<>(entities.size());
        for (CADEntity e : entities) {
            shpRecords.add(buildShpRecord(e.geometry(), shapeType));
        }

        writeSHP(base.resolveSibling(base.getFileName() + ".shp"), shapeType, shpRecords);
        writeSHX(base.resolveSibling(base.getFileName() + ".shx"), shapeType, shpRecords);
        writeDBF(base.resolveSibling(base.getFileName() + ".dbf"), entities);
        writeCPG(base.resolveSibling(base.getFileName() + ".cpg"));
        if (config.getCrs() != null) {
            writePRJ(base.resolveSibling(base.getFileName() + ".prj"), config.getCrs());
        }
    }

    // -------------------------------------------------------------------------
    // v1.10.0 一站式便捷入口
    // -------------------------------------------------------------------------

    /** 默认配置写出等价入口（v1.10.0 静态形式，与实例 {@link #write(List, Path)} 区分）。 */
    public static void writeWithDefaults(List<CADEntity> entities, Path path) throws IOException {
        new ShapefileWriter().write(entities, path);
    }

    /** 指定配置静态写出。 */
    public static void write(List<CADEntity> entities, Path path,
                             ShapefileWriteConfig config) throws IOException {
        new ShapefileWriter(config).write(entities, path);
    }

    /** 按图层分组的写出结果：图层名、输出文件路径、实体数。 */
    public record LayerFile(String layer, Path file, int count) {}

    /**
     * 按图层分组写出（v1.10.0）：每个图层生成一组 {@code .shp/.shx/.dbf/.cpg/.prj} 到
     * {@code dir}，图层名清洗为安全文件名（非法字符→下划线、Windows 保留名加前缀、
     * 重名追加序号、空图层名用 {@code "<序号>_DEFAULT_LAYER"}），使用默认配置。
     *
     * @return 每图层一条 {@link LayerFile}，按图层首次出现顺序
     */
    public static List<LayerFile> writeByLayer(Collection<CADEntity> entities,
                                               Path dir) throws IOException {
        return writeByLayer(entities, dir, ShapefileWriteConfig.defaults());
    }

    /** {@link #writeByLayer(Collection, Path)} 的可配置形式。 */
    public static List<LayerFile> writeByLayer(Collection<CADEntity> entities,
                                               Path dir,
                                               ShapefileWriteConfig config) throws IOException {
        Objects.requireNonNull(entities, "entities must not be null");
        Objects.requireNonNull(dir, "dir must not be null");
        Files.createDirectories(dir);

        Map<String, List<CADEntity>> groups = new LinkedHashMap<>();
        for (CADEntity e : entities) {
            String layer = e.getLayer() != null ? e.getLayer() : "";
            groups.computeIfAbsent(layer, k -> new ArrayList<>()).add(e);
        }

        ShapefileWriter writer = new ShapefileWriter(config);
        List<LayerFile> out = new ArrayList<>(groups.size());
        Set<String> usedNames = new HashSet<>();
        int idx = 0;
        for (Map.Entry<String, List<CADEntity>> g : groups.entrySet()) {
            String stem = uniqueLayerStem(g.getKey(), idx, usedNames);
            Path file = dir.resolve(stem + ".shp");
            writer.write(g.getValue(), file);
            out.add(new LayerFile(g.getKey(), file, g.getValue().size()));
            idx++;
        }
        return out;
    }

    /**
     * 从任意 JTS 几何列表写出 Shapefile（v1.10.0）：几何包装为类型 {@code "GEOMETRY"}、
     * 指定图层名（null/空时用默认图层）的实体后按配置写出，DBF 仅含内置列。
     */
    public static void writeGeometries(List<? extends Geometry> geometries, Path path,
                                       String layer) throws IOException {
        writeGeometries(geometries, path, layer, ShapefileWriteConfig.defaults());
    }

    /** {@link #writeGeometries(List, Path, String)} 的可配置形式。 */
    public static void writeGeometries(List<? extends Geometry> geometries, Path path,
                                       String layer, ShapefileWriteConfig config) throws IOException {
        Objects.requireNonNull(geometries, "geometries must not be null");
        String safeLayer = (layer != null && !layer.isBlank()) ? layer : "GEOM";
        List<CADEntity> entities = new ArrayList<>(geometries.size());
        for (Geometry g : geometries) {
            entities.add(CADEntity.builder("GEOMETRY").layer(safeLayer).geometry(g).build());
        }
        new ShapefileWriter(config).write(entities, path);
    }

    /** 图层名 → 合法文件名词干；重名追加 "_2" 等序号；空名用 "0_默认图层"。 */
    private static String uniqueLayerStem(String layer, int index, Set<String> used) {
        String stem = sanitizeLayerStem(layer);
        if (stem.isEmpty()) stem = index + "_DEFAULT_LAYER";
        String candidate = stem;
        int n = 2;
        while (!used.add(candidate.toUpperCase(Locale.ROOT))) {
            candidate = stem + "_" + n++;
        }
        return candidate;
    }

    private static final Set<String> WIN_RESERVED = Set.of(
            "CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");

    private static String sanitizeLayerStem(String layer) {
        if (layer == null) return "";
        String s = layer.replaceAll("[\\p{Cntrl}\\\\/:*?\"<>|]", "_").replaceAll("[. ]+$", "");
        if (s.length() > 80) s = s.substring(0, 80);
        if (WIN_RESERVED.contains(s.toUpperCase(Locale.ROOT))) s = "_" + s;
        return s;
    }

    // -------------------------------------------------------------------------
    // Shape type detection
    // -------------------------------------------------------------------------

    /** 检测实体列表中是否存在有效 Z 值（非 NaN）。 */
    private boolean hasZData(List<CADEntity> entities) {
        return entities.stream()
                .filter(e -> e.geometry() != null)
                .flatMap(e -> Arrays.stream(e.geometry().getCoordinates()))
                .anyMatch(c -> !Double.isNaN(c.getZ()));
    }

    /**
     * 按几何主体类型决定 Shapefile 的 shape type。
     *
     * @param useZ true 时返回 Z 变体（11/13/15），false 时返回 2D 变体（1/3/5）
     */
    private int detectDominantShapeType(List<CADEntity> entities, boolean useZ) {
        int points = 0, lines = 0, polys = 0;
        for (CADEntity e : entities) {
            Geometry g = e.geometry();
            if (g == null) continue;
            if (g instanceof Point || g instanceof MultiPoint) points++;
            else if (g instanceof LineString || g instanceof MultiLineString ||
                     g instanceof LinearRing) lines++;
            else if (g instanceof Polygon || g instanceof MultiPolygon) polys++;
            else if (g instanceof GeometryCollection gc) {
                for (int i = 0; i < gc.getNumGeometries(); i++) {
                    Geometry sub = gc.getGeometryN(i);
                    if (sub instanceof Point) points++;
                    else if (sub instanceof LineString || sub instanceof LinearRing) lines++;
                    else if (sub instanceof Polygon) polys++;
                }
            }
        }
        if (points == 0 && lines == 0 && polys == 0) return SHP_NULL;
        int base;
        if (polys >= lines && polys >= points) base = SHP_POLYGON;
        else if (lines >= points)              base = SHP_POLYLINE;
        else                                   base = SHP_POINT;

        if (!useZ) return base;
        return switch (base) {
            case SHP_POINT    -> SHP_POINTZ;
            case SHP_POLYLINE -> SHP_POLYLINEZ;
            case SHP_POLYGON  -> SHP_POLYGONZ;
            default           -> base;
        };
    }

    // -------------------------------------------------------------------------
    // SHP record builder
    // -------------------------------------------------------------------------

    private byte[] buildShpRecord(Geometry geom, int shapeType) {
        if (geom == null) return encodeNull();
        return switch (shapeType) {
            case SHP_POINT     -> encodePoint(geom);
            case SHP_POLYLINE  -> encodePolyline(geom);
            case SHP_POLYGON   -> encodePolygon(geom);
            case SHP_POINTZ    -> encodePointZ(geom);
            case SHP_POLYLINEZ -> encodePolylineZ(geom);
            case SHP_POLYGONZ  -> encodePolygonZ(geom);
            default            -> encodeNull();
        };
    }

    private byte[] encodeNull() {
        ByteBuffer b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(SHP_NULL);
        return b.array();
    }

    private byte[] encodePoint(Geometry geom) {
        Point p = null;
        if (geom instanceof Point pt) p = pt;
        else if (geom instanceof GeometryCollection gc && gc.getNumGeometries() > 0
                 && gc.getGeometryN(0) instanceof Point pt) p = pt;
        if (p == null) return encodeNull();

        ByteBuffer b = ByteBuffer.allocate(4 + 16).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(SHP_POINT);
        b.putDouble(p.getX());
        b.putDouble(p.getY());
        return b.array();
    }

    private byte[] encodePolyline(Geometry geom) {
        List<Coordinate[]> parts = new ArrayList<>();
        collectLineParts(geom, parts);
        if (parts.isEmpty()) return encodeNull();
        return encodeMultiPart(SHP_POLYLINE, parts);
    }

    private void collectLineParts(Geometry geom, List<Coordinate[]> parts) {
        if (geom instanceof LineString ls) {
            if (ls.getNumPoints() >= 2) parts.add(ls.getCoordinates());
        } else if (geom instanceof LinearRing lr) {
            parts.add(lr.getCoordinates());
        } else if (geom instanceof MultiLineString mls) {
            for (int i = 0; i < mls.getNumGeometries(); i++)
                collectLineParts(mls.getGeometryN(i), parts);
        } else if (geom instanceof GeometryCollection gc) {
            for (int i = 0; i < gc.getNumGeometries(); i++)
                collectLineParts(gc.getGeometryN(i), parts);
        }
    }

    private byte[] encodePolygon(Geometry geom) {
        List<Coordinate[]> parts = new ArrayList<>();
        collectPolygonParts(geom, parts);
        if (parts.isEmpty()) return encodeNull();
        return encodeMultiPart(SHP_POLYGON, parts);
    }

    private void collectPolygonParts(Geometry geom, List<Coordinate[]> parts) {
        if (geom instanceof Polygon poly) {
            // ESRI Shapefile 规范：外环顺时针（CW），内环（洞）逆时针（CCW）
            parts.add(ensureWinding(poly.getExteriorRing().getCoordinates(), false));
            for (int i = 0; i < poly.getNumInteriorRing(); i++)
                parts.add(ensureWinding(poly.getInteriorRingN(i).getCoordinates(), true));
        } else if (geom instanceof MultiPolygon mp) {
            for (int i = 0; i < mp.getNumGeometries(); i++)
                collectPolygonParts(mp.getGeometryN(i), parts);
        } else if (geom instanceof GeometryCollection gc) {
            for (int i = 0; i < gc.getNumGeometries(); i++)
                collectPolygonParts(gc.getGeometryN(i), parts);
        }
    }

    /**
     * 确保坐标序列为指定环绕方向（ccw=true 为逆时针，ccw=false 为顺时针）。
     * ESRI Shapefile 规范：外环 CW，内环（洞）CCW。
     */
    private Coordinate[] ensureWinding(Coordinate[] coords, boolean ccw) {
        boolean isCcw = isCounterClockwise(coords);
        if (isCcw == ccw) return coords;
        // 反转（不含重复的首尾点）
        Coordinate[] rev = Arrays.copyOf(coords, coords.length);
        for (int i = 0; i < rev.length / 2; i++) {
            Coordinate tmp = rev[i];
            rev[i] = rev[rev.length - 1 - i];
            rev[rev.length - 1 - i] = tmp;
        }
        return rev;
    }

    /** 简单有符号面积法判断环绕方向（CCW → signed area > 0）。 */
    private boolean isCounterClockwise(Coordinate[] coords) {
        double area = 0;
        int n = coords.length;
        for (int i = 0; i < n - 1; i++) {
            area += (coords[i].x * coords[i + 1].y) - (coords[i + 1].x * coords[i].y);
        }
        return area > 0;
    }

    private byte[] encodeMultiPart(int shapeType, List<Coordinate[]> parts) {
        int numParts  = parts.size();
        int numPoints = parts.stream().mapToInt(c -> c.length).sum();
        // content = 4 + 32 + 4 + 4 + 4*numParts + 16*numPoints bytes
        int contentBytes = 4 + 32 + 4 + 4 + 4 * numParts + 16 * numPoints;
        ByteBuffer b = ByteBuffer.allocate(contentBytes).order(ByteOrder.LITTLE_ENDIAN);

        b.putInt(shapeType);

        // Bounding box
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (Coordinate[] cs : parts) {
            for (Coordinate c : cs) {
                if (c.x < minX) minX = c.x; if (c.x > maxX) maxX = c.x;
                if (c.y < minY) minY = c.y; if (c.y > maxY) maxY = c.y;
            }
        }
        b.putDouble(minX); b.putDouble(minY); b.putDouble(maxX); b.putDouble(maxY);

        b.putInt(numParts);
        b.putInt(numPoints);

        // Parts index
        int offset = 0;
        for (Coordinate[] cs : parts) { b.putInt(offset); offset += cs.length; }

        // Points
        for (Coordinate[] cs : parts) {
            for (Coordinate c : cs) { b.putDouble(c.x); b.putDouble(c.y); }
        }

        return b.array();
    }

    // -------------------------------------------------------------------------
    // 3D (Z) record encoders
    // -------------------------------------------------------------------------

    private byte[] encodePointZ(Geometry geom) {
        Point p = null;
        if (geom instanceof Point pt) p = pt;
        else if (geom instanceof GeometryCollection gc && gc.getNumGeometries() > 0
                 && gc.getGeometryN(0) instanceof Point pt) p = pt;
        if (p == null) return encodeNull();

        double z = p.getCoordinate().getZ();
        if (Double.isNaN(z)) z = 0.0;

        ByteBuffer b = ByteBuffer.allocate(4 + 16 + 8 + 8).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(SHP_POINTZ);
        b.putDouble(p.getX()); b.putDouble(p.getY());
        b.putDouble(z);
        b.putDouble(0.0); // M
        return b.array();
    }

    private byte[] encodePolylineZ(Geometry geom) {
        List<Coordinate[]> parts = new ArrayList<>();
        collectLineParts(geom, parts);
        if (parts.isEmpty()) return encodeNull();
        return encodeMultiPartZ(SHP_POLYLINEZ, parts);
    }

    private byte[] encodePolygonZ(Geometry geom) {
        List<Coordinate[]> parts = new ArrayList<>();
        collectPolygonParts(geom, parts);
        if (parts.isEmpty()) return encodeNull();
        return encodeMultiPartZ(SHP_POLYGONZ, parts);
    }

    /**
     * 编码 PolylineZ / PolygonZ 记录。格式（小端）：
     * <pre>
     * int32 shape type
     * double[4] XY bounding box
     * int32 numParts  int32 numPoints
     * int32[numParts] parts index
     * double[2*numPoints] XY pairs
     * double[2] Z range  double[numPoints] Z values
     * double[2] M range  double[numPoints] M values (all 0)
     * </pre>
     */
    private byte[] encodeMultiPartZ(int shapeType, List<Coordinate[]> parts) {
        int numParts  = parts.size();
        int numPoints = parts.stream().mapToInt(c -> c.length).sum();

        int contentBytes = 4 + 32 + 4 + 4               // type + bbox + counts
                         + 4 * numParts                   // parts index
                         + 16 * numPoints                 // XY
                         + 16 + 8 * numPoints             // Z range + Z values
                         + 16 + 8 * numPoints;            // M range + M values
        ByteBuffer b = ByteBuffer.allocate(contentBytes).order(ByteOrder.LITTLE_ENDIAN);

        b.putInt(shapeType);

        // XY/Z bounding box
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (Coordinate[] cs : parts) {
            for (Coordinate c : cs) {
                if (c.x < minX) minX = c.x; if (c.x > maxX) maxX = c.x;
                if (c.y < minY) minY = c.y; if (c.y > maxY) maxY = c.y;
                double z = Double.isNaN(c.getZ()) ? 0.0 : c.getZ();
                if (z < minZ) minZ = z; if (z > maxZ) maxZ = z;
            }
        }
        b.putDouble(minX); b.putDouble(minY); b.putDouble(maxX); b.putDouble(maxY);
        b.putInt(numParts); b.putInt(numPoints);

        // Parts index
        int offset = 0;
        for (Coordinate[] cs : parts) { b.putInt(offset); offset += cs.length; }

        // XY pairs
        for (Coordinate[] cs : parts)
            for (Coordinate c : cs) { b.putDouble(c.x); b.putDouble(c.y); }

        // Z range + Z values
        b.putDouble(minZ); b.putDouble(maxZ);
        for (Coordinate[] cs : parts)
            for (Coordinate c : cs) b.putDouble(Double.isNaN(c.getZ()) ? 0.0 : c.getZ());

        // M range + M values (no measures, all zero)
        b.putDouble(0.0); b.putDouble(0.0);
        for (int i = 0; i < numPoints; i++) b.putDouble(0.0);

        return b.array();
    }

    // -------------------------------------------------------------------------
    // SHP file writer
    // -------------------------------------------------------------------------

    private void writeSHP(Path path, int shapeType, List<byte[]> records) throws IOException {
        // Compute file length: 50 (header in 16-bit words) + sum of (4+content/2) per record
        int fileLenWords = 50;
        for (byte[] rec : records) fileLenWords += 4 + rec.length / 2;

        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(path))) {
            out.write(shpHeader(shapeType, fileLenWords, records));
            for (int i = 0; i < records.size(); i++) {
                byte[] rec = records.get(i);
                // Record header: big-endian record number (1-based) + content length (16-bit words)
                ByteBuffer rh = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN);
                rh.putInt(i + 1);
                rh.putInt(rec.length / 2);
                out.write(rh.array());
                out.write(rec);
            }
        }
    }

    private byte[] shpHeader(int shapeType, int fileLenWords, List<byte[]> records) {
        ByteBuffer b = ByteBuffer.allocate(100);
        // Big-endian header fields
        b.order(ByteOrder.BIG_ENDIAN);
        b.putInt(9994);         // file code
        b.putInt(0); b.putInt(0); b.putInt(0); b.putInt(0); b.putInt(0); // unused
        b.putInt(fileLenWords); // file length in 16-bit words

        // Little-endian header fields
        b.order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(1000);          // version
        b.putInt(shapeType);     // shape type

        // Bounding box
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (byte[] rec : records) {
            if (rec.length < 4) continue;
            ByteBuffer rb = ByteBuffer.wrap(rec).order(ByteOrder.LITTLE_ENDIAN);
            int st = rb.getInt();
            // PointZ(11) 的 XY 布局与 Point(1) 相同；PolylineZ(13)/PolygonZ(15) 的 XY bbox 与 2D 版本同偏移
            if ((st == SHP_POINT || st == SHP_POINTZ) && rec.length >= 20) {
                double x = rb.getDouble(), y = rb.getDouble();
                if (x < minX) minX = x; if (x > maxX) maxX = x;
                if (y < minY) minY = y; if (y > maxY) maxY = y;
            } else if ((st == SHP_POLYLINE || st == SHP_POLYGON ||
                        st == SHP_POLYLINEZ || st == SHP_POLYGONZ) && rec.length >= 36) {
                double bx1 = rb.getDouble(), by1 = rb.getDouble();
                double bx2 = rb.getDouble(), by2 = rb.getDouble();
                if (bx1 < minX) minX = bx1; if (bx2 > maxX) maxX = bx2;
                if (by1 < minY) minY = by1; if (by2 > maxY) maxY = by2;
            }
        }
        if (Double.isInfinite(minX)) { minX = minY = 0; maxX = maxY = 0; }

        b.putDouble(minX); b.putDouble(minY); b.putDouble(maxX); b.putDouble(maxY);

        // Z range：从 Z 型记录中读出实际范围，其他情况写 0
        double zMin = 0, zMax = 0;
        if (shapeType == SHP_POINTZ || shapeType == SHP_POLYLINEZ || shapeType == SHP_POLYGONZ) {
            zMin = Double.POSITIVE_INFINITY; zMax = Double.NEGATIVE_INFINITY;
            for (byte[] rec : records) {
                if (rec.length < 4) continue;
                ByteBuffer rb = ByteBuffer.wrap(rec).order(ByteOrder.LITTLE_ENDIAN);
                int st = rb.getInt();
                if (st == SHP_POINTZ && rec.length >= 36) {
                    rb.getDouble(); rb.getDouble(); // skip X, Y
                    double z = rb.getDouble();
                    if (z < zMin) zMin = z; if (z > zMax) zMax = z;
                } else if ((st == SHP_POLYLINEZ || st == SHP_POLYGONZ) && rec.length > 36) {
                    // 跳过 XY bbox（4 doubles）→ 读 numParts/numPoints → 跳 parts+XY → 读 Z range
                    rb.getDouble(); rb.getDouble(); rb.getDouble(); rb.getDouble(); // XY bbox
                    int np = rb.getInt(), npt = rb.getInt();
                    rb.position(rb.position() + 4 * np + 16 * npt); // skip parts + XY
                    double zr0 = rb.getDouble(), zr1 = rb.getDouble();
                    if (zr0 < zMin) zMin = zr0; if (zr1 > zMax) zMax = zr1;
                }
            }
            if (Double.isInfinite(zMin)) { zMin = zMax = 0; }
        }
        b.putDouble(zMin); b.putDouble(zMax);
        b.putDouble(0); b.putDouble(0); // M range
        return b.array();
    }

    // -------------------------------------------------------------------------
    // SHX file writer
    // -------------------------------------------------------------------------

    private void writeSHX(Path path, int shapeType, List<byte[]> records) throws IOException {
        int fileLenWords = 50 + 4 * records.size();
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(path))) {
            out.write(shpHeader(shapeType, fileLenWords, records));
            int offsetWords = 50; // file header = 50 words
            ByteBuffer idx = ByteBuffer.allocate(8 * records.size()).order(ByteOrder.BIG_ENDIAN);
            for (byte[] rec : records) {
                idx.putInt(offsetWords);
                int contentWords = rec.length / 2;
                idx.putInt(contentWords);
                offsetWords += 4 + contentWords; // 4 = record header (8 bytes / 2)
            }
            out.write(idx.array());
        }
    }

    // -------------------------------------------------------------------------
    // DBF file writer
    // -------------------------------------------------------------------------

    /** DBF 列定义：名称、类型字符（C/N/D）、宽度、小数位、取值函数（null → 空白）。 */
    private record DbfColumn(String name, char type, int length, int decimals,
                             Function<CADEntity, String> text,
                             Function<CADEntity, Number> numeric) {}

    /** 动态计算 DBF 字段定义：内置 7 列 + {@link ShapefileWriteConfig#getFields()}。 */
    private List<DbfColumn> buildDbfColumns() {
        int dp = config.getCoordinateDecimalPlaces();
        int elevLen = Math.max(10, 6 + dp); // 符号+5位整数+小数点+dp 位小数，最小 10
        List<DbfColumn> cols = new ArrayList<>();
        cols.add(new DbfColumn("LAYER", 'C', 64, 0, e -> str(e.getLayer()), null));
        cols.add(new DbfColumn("ETYPE", 'C', 16, 0, e -> str(e.getType()), null));
        cols.add(new DbfColumn("TEXT", 'C', 254, 0, e -> str(e.getProperties().get("text")), null));
        cols.add(new DbfColumn("FEAT_CODE", 'C', 32, 0, e -> str(e.getProperties().get("featureCode")), null));
        cols.add(new DbfColumn("FEAT_TYPE", 'C', 64, 0, e -> str(e.getProperties().get("featureType")), null));
        cols.add(new DbfColumn("COLOR", 'N', 4, 0, null, e -> asNumber(e.getProperties().get("colorAci"))));
        cols.add(new DbfColumn("ELEVATION", 'N', elevLen, dp,
                null, e -> asNumber(e.getProperties().get("elevation"))));

        for (ShapefileField f : config.getFields()) {
            switch (f.getType()) {
                case NUMERIC -> cols.add(new DbfColumn(f.getName(), 'N', f.getLength(), f.getDecimals(),
                        null, f::resolveNumber));
                case DATE -> cols.add(new DbfColumn(f.getName(), 'D', 8, 0,
                        f::resolveText, null));
                default -> cols.add(new DbfColumn(f.getName(), 'C', f.getLength(), 0,
                        f::resolveText, null));
            }
        }
        return cols;
    }

    private static Number asNumber(Object v) {
        if (v instanceof Number n) return n;
        if (v == null) return null;
        try {
            String s = v.toString().trim();
            if (s.isEmpty()) return null;
            return (s.contains(".") || s.contains("e") || s.contains("E"))
                    ? Double.parseDouble(s) : Long.parseLong(s);
        } catch (NumberFormatException ignore) {
            return null;
        }
    }

    private void writeDBF(Path path, List<CADEntity> entities) throws IOException {
        List<DbfColumn> columns = buildDbfColumns();
        Charset cs = Charset.forName(config.getEncoding());
        int numFields  = columns.size();
        int recordSize = 1; // deletion flag
        for (DbfColumn c : columns) recordSize += c.length();

        int headerSize = 32 + 32 * numFields + 1;
        LocalDate today = LocalDate.now();

        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(path))) {
            // Header
            ByteBuffer h = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN);
            h.put((byte) 0x03);                      // version
            h.put((byte)(today.getYear() - 1900));   // year since 1900
            h.put((byte) today.getMonthValue());
            h.put((byte) today.getDayOfMonth());
            h.putInt(entities.size());               // number of records
            h.putShort((short) headerSize);          // header size
            h.putShort((short) recordSize);          // record size
            // remaining 20 bytes = 0
            out.write(h.array());

            // Field descriptors
            for (DbfColumn c : columns) {
                ByteBuffer f = ByteBuffer.allocate(32);
                byte[] nameBytes = c.name().getBytes("ASCII");
                f.put(nameBytes, 0, Math.min(nameBytes.length, 11));
                while (f.position() < 11) f.put((byte) 0);
                f.put((byte) c.type()); // type
                f.putInt(0);             // reserved
                f.put((byte) c.length());
                f.put((byte) c.decimals());
                while (f.position() < 32) f.put((byte) 0);
                out.write(f.array());
            }
            out.write(0x0D); // header terminator

            // Records
            for (CADEntity e : entities) {
                out.write(0x20); // not deleted
                for (DbfColumn c : columns) {
                    if (c.numeric() != null) {
                        writeDbfNumeric(out, c.numeric().apply(e), c.length(), c.decimals());
                    } else {
                        writeDbfField(out, c.text().apply(e), c.length(), cs);
                    }
                }
            }
            out.write(0x1A); // EOF marker
        }
    }

    private void writeDbfField(OutputStream out, String value, int length, Charset cs) throws IOException {
        byte[] bytes = truncateToBytes(value != null ? value : "", length, cs);
        out.write(bytes);
        for (int i = bytes.length; i < length; i++) out.write(0x20); // right-pad with spaces
    }

    /**
     * 按字节上限截断字符串，但不切断多字节字符：
     * 超长时回退到完整字符边界，避免 DBF 字段末尾出现半个汉字/半个 UTF-8 序列。
     */
    static byte[] truncateToBytes(String s, int maxBytes, Charset cs) {
        byte[] all = s.getBytes(cs);
        if (all.length <= maxBytes) return all;
        int end = s.length();
        while (end > 0) {
            end -= Character.charCount(s.codePointBefore(end));
            byte[] prefix = s.substring(0, end).getBytes(cs);
            if (prefix.length <= maxBytes) return prefix;
        }
        return new byte[0];
    }

    private void writeDbfNumeric(OutputStream out, Number value, int length, int decimals)
            throws IOException {
        String formatted;
        if (value == null) {
            formatted = " ".repeat(length);
        } else {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                formatted = " ".repeat(length);
            } else {
                String fmt = decimals > 0 ? "%." + decimals + "f" : "%.0f";
                formatted = String.format(Locale.ROOT, fmt, d);
                if (formatted.length() > length) formatted = formatted.substring(0, length);
                if (formatted.length() < length)
                    formatted = " ".repeat(length - formatted.length()) + formatted; // right-align
            }
        }
        out.write(formatted.getBytes("ASCII"));
    }

    // -------------------------------------------------------------------------
    // CPG file writer
    // -------------------------------------------------------------------------

    /**
     * 写出 CPG 文件，声明 DBF 字段内容的字符编码（如 {@code GBK}、{@code UTF-8}）。
     * QGIS / ArcGIS 依赖此文件正确解码中文，缺失时按系统默认编码猜测，容易乱码。
     */
    private void writeCPG(Path path) throws IOException {
        Files.writeString(path, Charset.forName(config.getEncoding()).name(),
                java.nio.charset.StandardCharsets.US_ASCII);
    }

    // -------------------------------------------------------------------------
    // PRJ file writer
    // -------------------------------------------------------------------------

    /**
     * 写出 PRJ 文件（Shapefile 坐标系定义）。
     *
     * <p>优先级：
     * <ol>
     *   <li>若 crs 以 WKT 关键字（{@code GEOGCS[}、{@code PROJCS[}、{@code COMPD_CS[}）开头，
     *       直接写入——用户自行提供了完整 WKT</li>
     *   <li>若 crs 为内置 EPSG 代号（如 {@code EPSG:4326}、{@code EPSG:4490}），
     *       写出对应的 WKT 字符串</li>
     *   <li>其他情况写出注释行（{@code # CRS: ...}），方便人工识别但 GIS 工具无法自动解析</li>
     * </ol>
     */
    private void writePRJ(Path path, String crs) throws IOException {
        String wkt = CrsRegistry.esriWktFor(crs);
        if (wkt == null) {
            wkt = "# CRS: " + crs.trim();  // 未知代号，退回注释（不能被 GIS 工具解析）
        }
        Files.writeString(path, wkt);
    }

    // -------------------------------------------------------------------------
    // Utilities
    // -------------------------------------------------------------------------

    private static String str(Object o) {
        return o instanceof String s ? s : (o != null ? o.toString() : "");
    }

    private static Path stripExtension(Path path) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = dot >= 0 ? name.substring(0, dot) : name;
        Path parent = path.getParent();
        return parent != null ? parent.resolve(base) : Path.of(base);
    }
}
