package com.nanodxf.output;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Shapefile 写出配置（Builder 模式）。
 *
 * <pre>{@code
 * ShapefileWriteConfig cfg = ShapefileWriteConfig.builder()
 *     .crs("EPSG:4490")
 *     .encoding("GBK")
 *     .coordinateDecimalPlaces(4)
 *     .dimension(ShapefileWriteConfig.ShapeDimension.AUTO)  // 默认，有 Z 自动写 3D
 *     .fields(ShapefileField.text("ZDH", "宗地号"))          // 自定义 DBF 列：列名 ZDH，取属性/ATTRIB tag "宗地号"
 *     .build();
 * new ShapefileWriter(cfg).write(entities, Paths.get("output.shp"));
 * }</pre>
 */
public final class ShapefileWriteConfig {

    /** 内置 DBF 列名，自定义字段不得与之冲突。 */
    static final List<String> RESERVED_DBF_COLUMNS =
            List.of("LAYER", "ETYPE", "TEXT", "FEAT_CODE", "FEAT_TYPE", "COLOR", "ELEVATION");

    /**
     * Shapefile 几何维度控制。
     *
     * <ul>
     *   <li>{@link #AUTO} — 自动检测：实体中任意坐标的 Z 值非 NaN 时写出 PointZ / PolylineZ /
     *       PolygonZ（Shape Type 11 / 13 / 15），否则退回 2D（默认）。</li>
     *   <li>{@link #XY}   — 强制 2D，忽略所有 Z 值。</li>
     *   <li>{@link #XYZ}  — 强制 3D；若坐标 Z 为 NaN，写出为 0.0。</li>
     * </ul>
     */
    public enum ShapeDimension { AUTO, XY, XYZ }

    private final String         crs;
    private final String         encoding;
    private final int            coordinateDecimalPlaces;
    private final ShapeDimension dimension;
    private final List<ShapefileField> fields;

    private ShapefileWriteConfig(Builder b) {
        this.crs                     = b.crs;
        this.encoding                = b.encoding;
        this.coordinateDecimalPlaces = b.coordinateDecimalPlaces;
        this.dimension               = b.dimension;
        this.fields                  = Collections.unmodifiableList(new ArrayList<>(b.fields));
    }

    public String         getCrs()                    { return crs; }
    public String         getEncoding()               { return encoding; }
    public int            getCoordinateDecimalPlaces() { return coordinateDecimalPlaces; }
    public ShapeDimension getDimension()              { return dimension; }
    /** 自定义 DBF 附加字段（v1.10.0），追加在内置 7 列之后；空列表表示仅写内置列。 */
    public List<ShapefileField> getFields()           { return fields; }

    /** 默认配置（无 CRS、GBK 编码、4 位坐标精度、AUTO 维度）。 */
    public static ShapefileWriteConfig defaults() {
        return builder().build();
    }

    public static Builder builder() { return new Builder(); }

    public static final class Builder {
        private String         crs                    = null;
        private String         encoding               = "GBK";
        private int            coordinateDecimalPlaces = 4;
        private ShapeDimension dimension               = ShapeDimension.AUTO;
        private final List<ShapefileField> fields      = new ArrayList<>();

        /**
         * 坐标参考系标识（如 {@code "EPSG:4490"}），写入 .prj 文件。
         * 内置支持 EPSG:4326、EPSG:4490 以及 CGCS2000 高斯投影带（EPSG:4534–4554）等；
         * 也可直接传入完整 WKT 字符串。传入 null 时不生成 .prj 文件。
         */
        public Builder crs(String crs) { this.crs = crs; return this; }

        /**
         * DBF 属性文件字符集（默认 GBK）。
         * 国内 GIS 工具（ArcGIS、QGIS、MapGIS 等）读取 DBF 时通常按 GBK 解码。
         */
        public Builder encoding(String encoding) { this.encoding = encoding; return this; }

        /** ELEVATION 字段小数位数（0~15，默认 4），同时影响字段宽度。 */
        public Builder coordinateDecimalPlaces(int places) {
            if (places < 0 || places > 15)
                throw new IllegalArgumentException("coordinateDecimalPlaces 范围 0~15");
            this.coordinateDecimalPlaces = places;
            return this;
        }

        /**
         * 几何维度模式（默认 {@link ShapeDimension#AUTO}）。
         * AUTO = 有 Z 数据时自动写 3D；XY = 强制 2D；XYZ = 强制 3D。
         */
        public Builder dimension(ShapeDimension dimension) {
            this.dimension = dimension;
            return this;
        }

        /**
         * 自定义 DBF 附加字段（v1.10.0），按声明顺序追加在内置 7 列之后。
         * 重复列名或与内置列（LAYER/ETYPE/TEXT/FEAT_CODE/FEAT_TYPE/COLOR/ELEVATION）
         * 冲突时抛 {@link IllegalArgumentException}。
         */
        public Builder fields(ShapefileField... f) {
            this.fields.addAll(Arrays.asList(f));
            return this;
        }

        /** {@link #fields(ShapefileField...)} 的列表形式。 */
        public Builder fields(List<ShapefileField> f) {
            this.fields.addAll(f);
            return this;
        }

        public ShapefileWriteConfig build() {
            Set<String> used = new HashSet<>(RESERVED_DBF_COLUMNS);
            for (ShapefileField f : fields) {
                String n = f.getName().toUpperCase(Locale.ROOT);
                if (!used.add(n))
                    throw new IllegalArgumentException("DBF 字段名重复或与内置列冲突: " + f.getName());
            }
            return new ShapefileWriteConfig(this);
        }
    }
}
