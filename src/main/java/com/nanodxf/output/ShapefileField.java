package com.nanodxf.output;

import com.nanodxf.entity.CADEntity;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Shapefile DBF 自定义属性字段定义（v1.10.0）。
 *
 * <p>通过 {@link ShapefileWriteConfig.Builder#fields(ShapefileField...)} 追加在内置 7 列
 * （LAYER/ETYPE/TEXT/FEAT_CODE/FEAT_TYPE/COLOR/ELEVATION）之后。值来源按 {@code key} 解析：
 * <ul>
 *   <li>内置键：{@code "layer"}、{@code "type"}、{@code "handle"} — 取实体基础字段</li>
 *   <li>其他键：{@code properties.get(key)}，未命中时回退 INSERT 展开的 ATTRIB
 *       （{@code insertAttributes} → {@code attributes}）同名 tag，再回退同名顶层属性
 *       （与 {@link CsvWriteConfig#getAttributeKeys()} 取值链一致）</li>
 * </ul>
 *
 * <p>类型推断：键为已知数值属性（elevation/colorAci/radius 等）时默认 N 型，否则 C 型；
 * 可用 {@link #number()}/{@link #text()} 显式覆盖。
 *
 * <pre>{@code
 * ShapefileWriteConfig cfg = ShapefileWriteConfig.builder()
 *     .crs("EPSG:4490")
 *     .fields(
 *         ShapefileField.text("宗地号", "ZDH").length(20),      // ATTRIB tag ZDH
 *         ShapefileField.number("面积", "AREA").decimals(2),   // 数值属性/属性面积
 *         ShapefileField.of("featureCategory"))               // 内置键，列名 FEATURECAT
 *     .build();
 * new ShapefileWriter(cfg).write(entities, Paths.get("output.shp"));
 * }</pre>
 */
public final class ShapefileField {

    /** DBF 字段类型。 */
    public enum Type {
        /** 字符型（最长 254 字节） */
        CHARACTER,
        /** 数值型（整型小数位为 0） */
        NUMERIC,
        /** 日期型（DBF D 型，值按 {@link #getPattern()} 解析后以 yyyyMMdd 写出） */
        DATE
    }

    /** 未指定列名时，DBF 列名的最大长度（超出按字节截断）。 */
    private static final int MAX_DBF_NAME_BYTES = 10;

    private final String name;
    private final String key;
    private final Type   type;
    private final int    length;
    private final int    decimals;
    private final String pattern;

    private ShapefileField(String name, String key, Type type, int length, int decimals, String pattern) {
        this.name     = name;
        this.key      = key;
        this.type     = type;
        this.length   = length;
        this.decimals = decimals;
        this.pattern  = pattern;
    }

    // -------------------------------------------------------------------------
    // 工厂方法
    // -------------------------------------------------------------------------

    /**
     * 通用定义：列名取 key 的大写（DBF 限长截断），类型按 key 自动推断，
     * C 型宽 64、N 型宽 16（小数位 4）。
     */
    public static ShapefileField of(String key) {
        Objects.requireNonNull(key, "key");
        Type inferred = inferType(key);
        return new ShapefileField(dbfName(key), key, inferred,
                inferred == Type.NUMERIC ? 16 : 64, inferred == Type.NUMERIC ? 4 : 0, null);
    }

    /** 字符型字段（C），默认宽 64。 {@code name} 为空时取 key 大写。 */
    public static ShapefileField text(String name, String key) {
        return typed(name, key, Type.CHARACTER, 64, 0);
    }

    /** 数值型字段（N），默认宽 16、小数位 4；整数值写出时不带小数。 */
    public static ShapefileField number(String name, String key) {
        return typed(name, key, Type.NUMERIC, 16, 4);
    }

    /** 整型字段（N，小数位 0），默认宽 11。 */
    public static ShapefileField integer(String name, String key) {
        return typed(name, key, Type.NUMERIC, 11, 0);
    }

    /**
     * 日期字段（D），默认输入格式 {@code yyyy-MM-dd}。
     * 值可为 {@link LocalDate}/{@link java.util.Date} 或字符串；字符串按 pattern 解析。
     */
    public static ShapefileField date(String name, String key, String pattern) {
        return new ShapefileField(dbfName(name, key), key, Type.DATE, 8, 0,
                pattern != null ? pattern : "yyyy-MM-dd");
    }

    private static ShapefileField typed(String name, String key, Type t, int len, int dp) {
        return new ShapefileField(dbfName(name, key), key, t, len, dp, null);
    }

    // -------------------------------------------------------------------------
    // 链式覆盖
    // -------------------------------------------------------------------------

    /** 返回覆盖字段类型的新实例（长度/小数位未显式设置时同步取默认值）。 */
    public ShapefileField type(Type t) {
        return switch (t) {
            case CHARACTER -> new ShapefileField(name, key, t, clampLen(length, 1, 254, 64), 0, null);
            case NUMERIC   -> new ShapefileField(name, key, t, clampLen(length, 1, 254, 16),
                                                 clampLen(decimals, 0, Math.min(15, Math.min(254, length) - 2), 4), null);
            case DATE      -> new ShapefileField(name, key, t, 8, 0, pattern != null ? pattern : "yyyy-MM-dd");
        };
    }

    /** 返回改为字符型的新实例（默认宽 64）。 */
    public ShapefileField text()  { return type(Type.CHARACTER); }
    /** 返回改为数值型的新实例（默认宽 16、小数位 4）。 */
    public ShapefileField number(){ return type(Type.NUMERIC); }

    /** C 型 1~254，N 型 1~254；越界抛异常。 */
    public ShapefileField length(int len) {
        int max = type == Type.DATE ? 8 : 254;
        if (len < 1 || len > max)
            throw new IllegalArgumentException("字段 " + name + " length 范围 1~" + max);
        int dp = Math.min(decimals, Math.max(0, len - 2));
        return new ShapefileField(name, key, type, len, dp, pattern);
    }

    /** N 型小数位（0~min(15, length-2)），非 N 型时忽略。 */
    public ShapefileField decimals(int dp) {
        if (type != Type.NUMERIC) return this;
        if (dp < 0 || dp > 15)
            throw new IllegalArgumentException("decimals 范围 0~15");
        int clamped = Math.min(dp, Math.max(0, length - 2));
        return new ShapefileField(name, key, type, length, clamped, pattern);
    }

    /** 日期字段的输入格式（默认 yyyy-MM-dd），非法 pattern 在写出该值时才报错。 */
    public ShapefileField pattern(String p) {
        if (type != Type.DATE) return this;
        return new ShapefileField(name, key, type, length, decimals,
                p != null ? p : "yyyy-MM-dd");
    }

    // -------------------------------------------------------------------------

    /** DBF 列名（大写，≤11 字节）。 */
    public String getName()    { return name; }
    /** 取值键（内置键或属性/ATTRIB tag）。 */
    public String getKey()     { return key; }
    public Type   getType()    { return type; }
    public int    getLength()  { return length; }
    public int    getDecimals(){ return decimals; }
    /** 日期输入格式，非日期字段为 null。 */
    public String getPattern() { return pattern; }

    // -------------------------------------------------------------------------
    // 值解析（供 ShapefileWriter 使用）
    // -------------------------------------------------------------------------

    /** 从实体解析原始值；无值返回 null。 */
    public Object resolve(CADEntity e) {
        switch (key) {
            case "layer": return e.getLayer();
            case "type":  return e.getType();
            case "handle": return e.getHandle();
            default: break;
        }
        Map<String, Object> props = e.getProperties();
        Object v = props.get(key);
        if (v == null) {
            Object m = props.get("insertAttributes");
            if (m == null) m = props.get("attributes");
            if (m instanceof Map<?, ?> map) v = map.get(key);
        }
        return v;
    }

    /** 解析并格式化为写出用字符串；无值或解析失败返回 null（写出为空白）。 */
    public String resolveText(CADEntity e) {
        Object v = resolve(e);
        if (v == null) return null;
        if (type == Type.DATE) return formatAsDbfDate(v);
        return String.valueOf(v);
    }

    /** 数值字段的原始 Number；无法转换返回 null。 */
    public Number resolveNumber(CADEntity e) {
        Object v = resolve(e);
        if (v instanceof Number n) return n;
        if (v == null) return null;
        try {
            String s = v.toString().trim();
            if (s.isEmpty()) return null;
            return s.contains(".") || s.contains("e") || s.contains("E")
                    ? Double.parseDouble(s) : Long.parseLong(s);
        } catch (NumberFormatException ignore) {
            return null;
        }
    }

    private String formatAsDbfDate(Object v) {
        if (v instanceof LocalDate ld) return ld.format(DateTimeFormatter.BASIC_ISO_DATE);
        if (v instanceof java.util.Date d)
            return LocalDate.ofInstant(d.toInstant(), java.time.ZoneId.systemDefault())
                    .format(DateTimeFormatter.BASIC_ISO_DATE);
        try {
            return LocalDate.parse(v.toString().trim(), DateTimeFormatter.ofPattern(pattern))
                    .format(DateTimeFormatter.BASIC_ISO_DATE);
        } catch (RuntimeException bad) {
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // 内部工具
    // -------------------------------------------------------------------------

    private static Type inferType(String key) {
        switch (key) {
            case "elevation": case "colorAci": case "radius": case "height":
            case "startAngle": case "endAngle": case "rotation": case "axisRatio":
            case "dimensionValue": case "scaleX": case "scaleY": case "scaleZ":
            case "mtextWidth": case "mlineScale": case "patternLength":
                return Type.NUMERIC;
            default:
                return Type.CHARACTER;
        }
    }

    private static String dbfName(String name, String key) {
        String base = (name != null && !name.isBlank()) ? name.trim() : key;
        String n = dbfName(base);
        if (n.startsWith("FIELD_")) n = dbfName(key);   // 列名无 ASCII 表达时退回 key
        return n;
    }

    /** 大写并把非 ASCII 安全字符替换为下划线；无法用 ASCII 表达时退回 key 大写。 */
    private static String dbfName(String raw) {
        String upper = raw.toUpperCase(Locale.ROOT);
        if (StandardCharsets.US_ASCII.newEncoder().canEncode(upper)) {
            String cleaned = upper.replaceAll("[^A-Z0-9_]", "_");
            return cleaned.length() <= MAX_DBF_NAME_BYTES
                    ? cleaned : cleaned.substring(0, MAX_DBF_NAME_BYTES);
        }
        // 中文列名等无法写入 DBF 头（ASCII 字段名），用 key 的 ASCII 形式兜底
        String fallback = raw.replaceAll("[^A-Za-z0-9_]", "").toUpperCase(Locale.ROOT);
        if (fallback.isEmpty()) fallback = "FIELD_" + Integer.toHexString(raw.hashCode() & 0x7FFF);
        return fallback.length() <= MAX_DBF_NAME_BYTES
                ? fallback : fallback.substring(0, MAX_DBF_NAME_BYTES);
    }

    private static int clampLen(int v, int min, int max, int def) {
        if (v < min || v > max) return def;
        return v;
    }
}
