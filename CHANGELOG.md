# Changelog

所有版本的变更记录遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.0.0/) 格式，
版本号遵循 [Semantic Versioning](https://semver.org/lang/zh-CN/)。

---

## [1.10.0] - 2026-12-31

### 新增

- **`ShapefileField` 自定义 DBF 字段**：`ShapefileWriteConfig.fields(...)` 在内置 7 列之后追加自定义列，支持字符（C）/ 数值（N）/ 日期（D）三型。取值键优先 `properties`，未命中回退 INSERT 展开的 ATTRIB tag（`insertAttributes` → `attributes`），与 CSV `attributeKeys` 取值链一致；数值字段的字符串值（如 `"123.456"`）自动转换。中文/非法列名自动回退为 key 的 ASCII 大写形式（DBF 列名 ≤11 字节）；与内置列或彼此重名时 `build()` 抛异常。
- **`ShapefileWriter.writeByLayer(entities, dir[, config])` 按图层分组写出**：每图层产出一组 `.shp/.shx/.dbf/.cpg/.prj`，图层名清洗为合法文件名（非法字符→下划线、Windows 保留名加前缀、重名追加序号、空图层用 `<序号>_DEFAULT_LAYER`），返回按图层首现顺序的 `LayerFile(layer, file, count)` 列表。
- **`ShapefileWriter.writeGeometries(geometries, path[, layer][, config])`**：从任意 JTS 几何列表直接写 Shapefile，自动包装为 `GEOMETRY` 类型实体，无需手工构造 `CADEntity`。
- **静态便捷入口**：`ShapefileWriter.write(entities, path, config)`、`writeWithDefaults(entities, path)`，与实例 `write` 行为一致。

### 变更

- `ShapefileWriter` DBF 写出重构为动态列定义（内置列行为与字节输出完全不变，既有 7 列的顺序、宽度、编码均保持 v1.9.0 语义）。

---

## [1.9.0] - 2026-11-17

### 新增

- **`CrsTransform` 坐标投影换算**（`com.nanodxf.crs`）：高斯克吕格 / UTM / Web Mercator 平面坐标 ↔ 经纬度，纯 Java 实现（Snyder 级数，中央经线 ±3.5° 内毫米级精度），无第三方投影库。支持 EPSG:4534–4554（CGCS2000 3° 带无带号）、4513–4533（3° 带含带号）、4491–4512（6° 带含带号）、32601–32660 / 32701–32760（UTM 北/南）、3857、4326/4490；带号前缀 Y（如 36500000）自动识别 3°/6° 带；`transformGeometry` / `transformEntities` 批量转换（Z 保留）。CGCS2000 与 WGS84 视为同一基准（厘米级差异）。
- **`FeatureCodeRegistry` 自定义地物编码**：`register` / `registerAll` / `loadCsv`（UTF-8/GBK，支持表头与注释行）/ `clearCustom`。自定义码优先于内置 GB/T 20257 表，`parse()` 前注册即在解析富化链路自动生效。
- **`AreaStats` 按地物编码面积报表**：按 `featureCode` 汇总图斑数量与总面积（Polygon/MultiPolygon、闭合 LinearRing、闭合 LWPOLYLINE、HATCH 集合），支持 `$INSUNITS` 换算为平方米，亩/公顷导出；`summary` 文本报表 + `writeCsv` CSV 导出；无编码实体归入 `(无编码)`。
- **`CsvWriteConfig.attributeKeys`**：将 INSERT 展开注入的 ATTRIB tag-value（`insertAttributes`，兜底 `attributes` 与同名实体属性）展平为独立 CSV 列，追加在固定列之后，缺失输出 noDataValue。

---

## [1.8.1] - 2026-11-17

### 修复

- **Shapefile 多边形环向与 ESRI 规范相反**：`ShapefileWriter` 此前强制外环逆时针（CCW）、内环顺时针（CW），而 ESRI Shapefile 规范要求外环顺时针（CW）、洞逆时针（CCW）。严格按规范读取的软件会把外环误判为洞。现已纠正环向及注释。
- **单位换算遗漏长度类属性**：`$INSUNITS` 非米时，`CADParser` 只换算几何坐标与 `elevation`，`height`、`radius`、`mtextWidth`、`majorAxisX/Y`、`mlineScale`、`dimPoint1/2`、`controlPoints`、`dimensionValue` 仍留在原单位（毫米图纸解析后圆心是米、字高仍是毫米）。现长度类属性随几何同步换算；角度标注（类型 2/5）的实测值为度，不换算。
- **INSERT 展开忽略块基点**：`InsertHandler` 的仿射变换未扣除 BLOCK 头部基点（code 10/20/30），基点非零的块展开后整体偏移。现按 `插入点 + R·S·(实体坐标 − 块基点)` 变换，嵌套 INSERT 逐层正确组合。

---

## [1.8.0] - 2026-10-29

### 修复

- **R2007 写出句柄跨段冲突**：此前用户线型（`0xA0+`）、图层（`0x10+`）、用户块记录（`0x200+`）、块内实体（`0x300+`）、主实体（`0x100+`）各自独立编号，实体或块数量较大时会生成重复 handle，导致 CAD 打开报"句柄重复"或丢失实体。现改为统一由 `HandleAllocator` 从 `0x100` 起单计数器分配，所有句柄全局唯一。
- **`$HANDSEED` 硬编码**：HEADER 中固定写 `2000`，实体数超过约 7900 时小于实际最大句柄。现按图层/线型/块/实体数量动态估算上界并写入。
- **MTEXT 换行与转义字符写出**：`text` 属性中的裸换行会破坏 group value 结构（DXF 每个值必须单行），字面量 `\`、`{`、`}` 也会被读取端误判为控制码。写出时换行转 `\P`、字面量转义为 `\\` / `\{` / `\}`；`MTextCleaner` 增加对应反转义（私有区占位符保护），实现 MTEXT 文本写出→解析原样还原。

### 新增

- **`DXFWriteConfig.insunits(int)`**：写入 HEADER 的 `$INSUNITS`，默认 `6`（米），可选 `4`（毫米）等 0~20 的 DXF 单位码。
- **`ParseConfig.maxInsertEntities(int)`**：单个 INSERT 递归展开的实体总量上限，默认 100000。块嵌套的扇出是乘性的，达到上限即停止展开并记录 `WARN`，已展开部分照常返回（不再退化为插入点）。

---

## [1.7.3] - 2026-10-29

### 修复

- **单条坏实体中断整份解析**：`EntityDispatcher.dispatch` 此前未捕获 handler 异常，一个格式非法的 group code（如 `LWPOLYLINE` 的坐标写成 `abc`）会让整个 `parse()` 抛出 `NumberFormatException`。现改为捕获 `RuntimeException`、记录 `WARN` 级 `ParseError`（含实体类型与 handle）后跳过该实体，其余实体正常解析。
- **段级失败中断整份解析**：`CADParser` 对 section 解析器增加异常隔离，单段失败记录 `WARN` 并继续扫描下一段；`HeaderParser` 的 `$INSUNITS` / `$MEASUREMENT` / `$CONTOURINTERVAL` 数值格式非法时使用默认值并告警。
- **输出受 JVM 默认 Locale 影响**：`DXFWriter`、`GeoJsonSerializer`、`SvgWriter`、`ShapefileWriter` 中所有数值格式化补齐 `Locale.ROOT`，修复德语等区域设置下坐标被写成 `1234,5678`（GeoJSON 非法、DXF/DBF 数值错误）的问题。GeoJSON 坐标遇 NaN/Infinity 时输出 `null` 而非非法数字字面量。
- **DBF 中文字段被截断成半个字符**：`ShapefileWriter` 的字段写入改为按字符边界截断，中文长文本不再在末尾产生无效字节序列；同时新增 `.cpg` 文件声明 DBF 编码，避免 GIS 软件按系统编码误读导致乱码。
- **圆弧离散采样失控**：`Discretizer.arc` 的采样段数限制在 `[8, 2000]`，并对 `tolerance/r` 做钳制，避免大半径 + 极小容差生成的百万级点列以及 `acos` 参数越界。

### 变更

- 容错行为变更：handler 抛错时返回空列表（`dispatch` 仍以 `null` 表示"类型未注册"，语义不变）。

---

## [1.7.2] - 2026-10-28

### 新增

- **编码覆盖 API**：`ParseConfig.Builder.encoding(Charset)` / `encoding(String)`，可跳过自动检测强制指定文件编码（如 `GB18030`、`UTF-16LE`）。
  - 新增 `ParseConfig.getEncoding()`；为 null 时仍走原有自动检测链路。
  - `DXFReader.open(Path, Charset)` 重载，原 `open(Path)` 行为不变。
- **LTYPE 线型图案解析**：`LineTypeDef` 新增 `patternLength`（组码 40）与 `patternElements`（组码 49）。
  - 通过 `ParseResult.getLineTypes()` 读取，可还原虚线/点划线等线型的图案定义。
- **CRS 注册表**：新增 `com.nanodxf.output.CrsRegistry`，集中维护 EPSG 代号 → ESRI WKT / OGC WKT 双方言映射。
  - 覆盖 WGS84(4326)、CGCS2000(4490)、CGCS2000 3° 高斯-克吕格(4534–4554)、UTM(32644–32654)、Web Mercator(3857)。
  - Shapefile `.prj` 使用 ESRI 方言，GeoPackage `gpkg_spatial_ref_sys` 使用 OGC 方言，修正此前两种输出共用同一段 WKT 的问题。
- **几何容差常量**：新增 `com.nanodxf.geometry.GeometryConstants`（`EPS` / `ANGLE_EPS` / `BULGE_EPS` / `SPAN_EPS` / `SPLINE_TOLERANCE`），消除各 Handler 中散落的魔法数字。

### 修复

- `ShapefileWriter` 与 `GeoPackageWriter` 各自内联的 WKT 常量表重复且方言混用，统一收敛到 `CrsRegistry`。

---

## [1.7.1] - 2026-10-28

### 新增

- **HATCH 样条边界边**：`HatchHandler` 支持边界路径中 `edgeType=4`（Spline）的边，此前该类型边界被整体丢弃或降级。
- **`ParseResult` 元数据访问 API**：新增 `getLayers()`、`getTextStyles()`、`getLineTypes()`，无需再自行解析 TABLES 段即可获得图层/文字样式/线型定义。

### 修复

- 空 `catch` 块静默吞掉解析异常：`LeaderHandler` / `MultiLeaderHandler` / `SplineHandler` 改为 `FINE` 级别日志记录原因，异常仍不中断解析。
- `TopologyChecker` / `GeomSimplifier` 捕获范围扩大到 `TopologyException | IllegalArgumentException`，避免 JTS 几何异常逃逸到调用方。
- `V150Test` 中被注释掉的临时文件清理逻辑已恢复。

### 构建

- `central-publishing-maven-plugin` 由 `0.5.0` 升级至 `0.12.0`，修复发布时 Sonatype 返回字段超出旧版 model 导致的 `Unrecognized field "warnings"` 报错。

---

## [1.7.0] - 2026-05-29

### 新增

**方向 A — 拓扑修复 API**（`com.nanodxf.topology`）

- `TopologyFixer`：`fix(entities)` / `fix(entities, config)` 静态方法，按顺序执行三项修复。
- `TopologyFixConfig`（Builder 模式）：`rules()`（仅支持三条可修复规则）、`snapTolerance()`（默认 0.001）、`maxFixes()`（默认 10000）。
- `TopologyFixResult`（不可变）：`entities()`、`fixedByRule()`（EnumMap）、`hasChanges()`、`summary()`、`fixMs()`。
- 三条修复规则：
  - `DUPLICATE_ENTITY`：EntityIndex `equalsExact` 去重，O(n log n)。
  - `ZERO_LENGTH`：`removeIf` 过滤零长线、零面积多边形，O(n)。
  - `DANGLING_ENDPOINT`：STRtree 近邻查询，将近邻端点对 snap 到中点，重建 LineString。

**方向 B — 多段线→多边形重建**（`com.nanodxf.geometry`）

- `PolygonBuilder`：将 LinearRing 实体转为真正的 Polygon，自动识别孔洞。
  - `build(entities)` — JTS `Polygonizer` 孔洞检测（退化为 `buildSimple` 兜底）。
  - `buildSimple(entities)` — 直接转换，无孔洞检测，速度更快。
  - 输出实体保留原图层、handle、properties，类型改为 `"POLYGON"`。

**方向 C — 几何简化**（`com.nanodxf.geometry`）

- `GeomSimplifier`：对实体列表做顶点抽稀，减少点数。
  - `simplify(entities, tolerance)` — 默认 `TOPOLOGY_PRESERVING`。
  - `simplify(entities, tolerance, mode)` — 显式指定算法。
  - `simplifyContours(ContourSet, tolerance)` — 返回新 `ContourSet`，退化等高线自动丢弃。
- `SimplifyMode` 枚举：`TOPOLOGY_PRESERVING`（默认，闭合环安全）/ `DOUGLAS_PEUCKER`（开放线，速度更快）。

**方向 D — 图层统计量算**（新包 `com.nanodxf.stat`）

- `LayerStats`：`compute(entities)` / `compute(entities, metadata)` 按图层统计，结果按实体数量降序排列。
  - 传入 `DrawingMetadata` 时自动换算长度（→ 米）和面积（→ 平方米）。
  - `summary(stats)` 格式化文本表格。
- `LayerStatRow`（不可变）：`getLayer()`、`getCount()`、`getTotalLength()`、`getTotalArea()`、`getTypeBreakdown()`、`toTableRow()`。

**方向 E — 点云 CSV 输出**（`com.nanodxf.output`）

- `CsvWriter`：`write(entities, path)` / `write(entities, path, config)` / `write(entities, writer, config)`。
  - 几何质心作为坐标（Point 直接取坐标，其他取 `getCentroid()`）；几何为 null 的实体跳过。
  - CSV 引号转义（RFC 4180）。
- `CsvWriteConfig`（Builder 模式）：`fields()`、`delimiter()`、`writeHeader()`、`charset()`、`noDataValue()`。
- `CsvField` 枚举：`X`, `Y`, `Z`, `HANDLE`, `LAYER`, `TYPE`, `ELEVATION`, `FEATURE_CODE`, `COLOR`。

**方向 F — 等高线→DEM + ASCII Grid 输出**（新包 `com.nanodxf.dem`）

- `DemBuilder`：`build(contourSet, cellSize)` / `build(contourSet, cellSize, noDataValue)`。
  - 从等高线顶点采样 → JTS `DelaunayTriangulationBuilder` 建 TIN → 重心插值。
  - 格点在 TIN 外时标记 NODATA。
- `DemGrid`（不可变）：`get(row, col)`、`validCount()`，数据布局行 0 = 最北行。
- `AscGridWriter`：`write(dem, path)` / `write(dem, writer)`，输出标准 ESRI ASCII Grid（`.asc`）格式。

**方向 G — 坡度/坡向分析**（`com.nanodxf.dem`）

- `SlopeAnalyzer`：`analyze(dem)` 对整个 DEM 格网计算坡度和坡向。
  - 算法：Horn's method（3×3 邻域加权有限差分）。
  - 坡度：[0°, 90°]；边界格点用中心值填充退化处理。
- `SlopeGrid`：`getSlope(row, col)`（度）、`getAspect(row, col)`（度，正北=0°，顺时针；平地=-1）、`meanSlope()`。

**方向 H — 图幅接边检查**（新包 `com.nanodxf.sheet`）

- `SheetEdgeMatcher`：线状要素端点接边检查，STRtree O(n log n) 查询。
  - `matchVertical(A, B, edgeX, bandWidth, gapTolerance)` — 竖直接边线。
  - `matchHorizontal(A, B, edgeY, bandWidth, gapTolerance)` — 水平接边线。
  - `match(A, B, band, gapTolerance)` — 任意接边带（`Envelope`）。
- `SheetEdgeReport`（不可变）：`getGaps()`、`isClean()`、`summary()`。
- `EdgeGap`：裂缝记录，含两侧实体引用和端点距离。

### 修复

- `TopologyChecker.checkDanglingEndpoints`：修复 `DANGLING_ENDPOINT` 规则从不触发的 Bug（`n != owner` 比较引用永远为 true）；改用 EP_index 伪 handle 做同实体判别。
- `ContourSet.byElevation()`：返回类型改为 `NavigableMap`，实际返回 `Collections.unmodifiableNavigableMap`（原返回可变 TreeMap 与 Javadoc 不符）。
- `ElevationAnnotation.parseElevation`：改为 `public static`（原包私有导致包外调用编译失败）。

### 依赖变更

无新增依赖。全部功能复用现有 JTS 1.19.0（`DelaunayTriangulationBuilder` 属 jts-core 内置类）。

---

## [1.6.0] - 2026-05-28

### 新增

**方向 A — OCS/WCS 坐标变换（正确性修复）**

- 新增 `OcsTransformer`（`geometry` 包）：实现 DXF 任意轴算法（Arbitrary Axis Algorithm），将实体坐标系（OCS）还原为世界坐标系（WCS）。
- 修改 8 个 handler 支持 code 210/220/230 拉伸向量：`ArcHandler`、`CircleHandler`、`TextHandler`、`MTextHandler`、`PointHandler`、`LWPolylineHandler`、`SolidHandler`、`ThreeDFaceHandler`。
- 快速路径：拉伸向量为默认值 (0,0,1) 时不做矩阵运算，对标准 2D 图纸零性能开销。

**方向 B — SVG 矢量输出**

- 新增 `SvgWriter` + `SvgWriteConfig`（`output` 包），纯 Java 零依赖，输出标准 SVG 1.1。
- 几何映射：`Point`→`<circle>`，`LineString`→`<polyline>`，`LinearRing`→`<polygon>`，`Polygon`→`<path fill-rule="evenodd">`（含洞）。
- 图层按 `<g id="layerName">` 分组；颜色从 `colorRgb` / `colorAci` 属性自动解析为 CSS hex。
- ViewBox 从实体几何包围盒自动计算（不依赖 `$EXTMIN/$EXTMAX`），Y 轴通过 `scale(1,-1)` 翻转。
- `SvgWriteConfig` 参数：`width`（输出宽度）、`strokeWidthPx`、`pointRadiusPx`、`background`（背景色）、`layerOrder`（图层渲染顺序）。

**方向 C — 解析过滤 API**

- `ParseConfig` 新增三个过滤参数（均大小写不敏感）：
  - `includeLayers(String...)` — 图层白名单，只解析指定图层。
  - `excludeLayers(String...)` — 图层黑名单，跳过指定图层（白名单内的图层不受影响）。
  - `includeTypes(String...)` — 实体类型白名单，只解析指定类型（不计入 skippedEntityTypes）。
- `EntitiesParser`（`parse()` 和 `spliterator()`）在 dispatcher 调用前过滤，避免无效 JTS 对象创建。
- `parseStream()` 流式 API 同步应用过滤，行为与 `parse()` 一致。

**方向 D — 测绘专项 API**（新包 `com.nanodxf.survey`）

- `ContourHelper`：从实体列表提取等高线（LWPOLYLINE/POLYLINE），按高程分组。
  - `extract(entities)` / `extract(entities, layers...)` — 返回 `ContourSet`，支持图层白名单。
  - 高程提取优先级：`elevation` 属性（code 38）> 顶点 Z 均值。
- `ContourSet`：等高线集合（内部 `TreeMap<Double, List<CADEntity>>`）。
  - `byElevation()` / `elevations()` / `range()` / `validate(contourInterval)` / `summary()`。
  - `validate()` 检查高程值是否为等高距整数倍（容差 1%），返回异常高程列表。
- `ElevationAnnotation`：POINT 实体与附近 TEXT/MTEXT 高程注记自动配对。
  - `link(entities, searchRadius)` — 利用 `EntityIndex` 空间近邻查询，返回 `Map<CADEntity, Double>`。
  - 支持匹配格式：`H=25.30`、`h=100.5`、`▽12.345`、纯小数 `50.1234`。
- 新增 `AttDefHandler`：解析 ATTDEF（块属性定义）→ `CADEntity`（type=`"ATTDEF"`），提取 tag / prompt / 默认值。
- 新增 `EntityProperty.PROMPT` 常量；`EntityDispatcher` 注册 `ATTDEF`；`CADEntity.Types.ATTDEF` 常量。

**方向 E — 拓扑检查 API**（新包 `com.nanodxf.topology`）

- `TopologyChecker`：主入口，`check(entities)` / `check(entities, config)` 静态方法。
- `TopologyCheckConfig`（Builder 模式）：`rules()`、`snapTolerance()`、`maxErrors()`、`contourLayers()`、`lineConnectLayers()`。
- `TopologyReport`：`isValid()`、`getErrors()`、`byRule(rule)`、`errorCountByRule()`、`summary()`。
- `TopologyError`：`rule`、`entity`、`otherEntity`（配对类规则）、`location`（JTS Geometry，可直接叠加显示）、`message`。
- 5 条规则（`TopologyRule` 枚举）：
  - `DUPLICATE_ENTITY`：EntityIndex 近邻查询 + `equalsExact`，O(n log n)。
  - `SELF_INTERSECTION`：JTS `IsValidOp`，O(n)。
  - `ZERO_LENGTH`：`getLength()` / `getArea()` 阈值判断，O(n)。
  - `DANGLING_ENDPOINT`：端点 STRtree 近邻查询，O(n log n)。
  - `CONTOUR_CROSSING`：EntityIndex 候选过滤 + `PreparedGeometry.crosses()`，O(n log n + k)。
- `maxErrors` 上限（默认 1000）防止大文件内存溢出。

### 测试（新增 22 个）

**方向 A（3 个）**
- `ocsTransformer_defaultExtrusion_shouldReturnOriginalCoords`
- `ocsTransformer_yAxisExtrusion_shouldTransformCorrectly`
- `circleHandler_withZDownExtrusion_shouldProduceWcsGeometry`

**方向 B（4 个）**
- `svgWriter_lineString_shouldProducePolylineElement`
- `svgWriter_polygon_withHole_shouldUsePathWithFillRule`
- `svgWriter_point_shouldProduceCircleElement`
- `svgWriter_layerGrouping_shouldWrapInGElement`

**方向 C（3 个）**
- `parseConfig_includeLayer_shouldSkipOtherLayers`
- `parseConfig_includeType_shouldSkipOtherTypes`
- `parseConfig_excludeLayer_shouldSkipMatchingLayer`

**方向 D（6 个）**
- `contourHelper_shouldGroupByElevation`
- `contourHelper_validate_shouldDetectWrongElevations`
- `contourHelper_range_shouldReturnMinMax`
- `elevationAnnotation_shouldLinkPointToNearestText`
- `elevationAnnotation_shouldExtractHPattern`
- `attDefHandler_shouldExtractTagAndPrompt`

**方向 E（6 个）**
- `topologyChecker_cleanData_shouldReturnNoErrors`
- `topologyChecker_duplicateEntity_shouldDetect`
- `topologyChecker_selfIntersection_shouldDetect`
- `topologyChecker_zeroLength_shouldDetect`
- `topologyChecker_danglingEndpoint_shouldDetect`
- `topologyChecker_contourCrossing_shouldDetect`

### 依赖变更

无新增依赖。全部功能纯 Java 实现，复用现有 JTS 1.19.0。

---

## [1.5.0] - 2026-05-25

### 新增

**方向 D — 解析补全：4 种常见跳过实体**

- `MlineHandler`：MLINE（多线）→ 基准轴线 `LineString`（闭合时为 `LinearRing`），MLINESTYLE 样式名、对正方式、比例存入 properties（`mlineStyle` / `mlineJustification` / `mlineScale`）。
- `WipeoutHandler`：WIPEOUT（遮罩）→ 矩形包围框 `Polygon`，从插入点 + U/V 像素向量计算四角坐标，`wipeout=true` 属性标识。
- `ImageHandler`：IMAGE（栅格图像引用）→ 矩形包围框 `Polygon`，图像路径从关联 IMAGEDEF 对象（code 340 → `ctx.objectData`）提取存入 `imagePath` 属性；句柄存入 `imageDefHandle`。
- `ToleranceHandler`：TOLERANCE（形位公差框）→ 插入点 `Point`，公差字符串存入 `text`，样式名存入 `style`。
- `EntityDispatcher` 注册以上 4 个 handler，对应类型不再 SKIP。

**方向 B — 空间查询 API**

- `EntityIndex`：基于 JTS `STRtree` 的实体空间索引，懒建（首次查询时 O(n log n) 建树，线程安全）。
  - `query(Envelope)` — 包围盒粗筛，O(log n + k)
  - `query(Envelope, String layer, String type)` — 空间 + 属性组合过滤
  - `byLayer(String)` — 全量图层过滤，O(n)
  - `byType(String)` — 全量类型过滤（大小写不敏感），O(n)
  - `size()` / `indexedSize()` — 总实体数 / 已索引实体数
- `ParseResult.index()` — 懒建 `EntityIndex`，通过 `AtomicReference` 保证线程安全，多次调用返回同一实例。

**方向 C — 写出补全：注记类实体**

- `DIMENSION` 写出（`DXFWriter`）：
  - R12：写出最小有效 DIMENSION（占位块名 `*D0`，含文字中点、定义点、实测值、类型）
  - R2007：完整子类标记（`AcDbDimension` + `AcDbAlignedDimension` / `AcDbRotatedDimension` 等，按 `dimensionType` 属性自动选择）
- `LEADER` 写出（`DXFWriter`）：
  - R12：写出 LEADER 实体（顶点列表、箭头类型、路径类型）
  - R2007：同上，含 `AcDbLeader` 子类标记、Z 坐标
- `MULTILEADER` 写出：R12/R2007 均降级为 LEADER 实体输出
- `MTEXT` 写出增强：
  - 宽度（`mtextWidth` → code 41），默认 0.0（不限宽）
  - 附着点（`mtextAttachment` → code 71），默认 1（左上）
  - 旋转角（`rotation` → code 50）
  - 文字样式（`style` → code 7）

**方向 A — GeoPackage 输出**

- `GeoPackageWriter`：纯 Java 实现（依赖 `org.xerial:sqlite-jdbc 3.46.0.0`），输出 OGC GeoPackage `.gpkg` 单文件。
  - 按几何类型分三张特征表：`points`（Point）、`linestrings`（LineString/MultiLineString）、`polygons`（Polygon/MultiPolygon）
  - 几何列（`geom`）采用 GeoPackage WKB 编码（GP 魔术字节 `0x4750` + 版本 + flags + SRS ID + ISO 2D WKB，小端字节序）
  - 属性列：`layer TEXT`、`etype TEXT`、`text TEXT`、`feat_code TEXT`、`feat_type TEXT`、`color INTEGER`、`elevation REAL`
  - 必需元数据表：`gpkg_spatial_ref_sys`（含 WGS84/4490/3857/32649 内置 WKT）、`gpkg_contents`、`gpkg_geometry_columns`
  - SQLite pragma：`application_id=0x47504B47`（GPKG），`user_version=10200`（GeoPackage v1.2.0）
  - 空几何跳过；空类型表不创建
- `GeoPackageWriteConfig`（Builder 模式）：`crs`、`coordinateDecimalPlaces`

**新增 EntityProperty 常量（v1.5.0）**

| 常量 | 类型 | 说明 |
|---|---|---|
| `MTEXT_WIDTH` | Double | MTEXT 参考宽度（code 41） |
| `MTEXT_ATTACHMENT` | Integer | MTEXT 附着点（code 71，1-9） |
| `MLINE_STYLE` | String | MLINE 样式名 |
| `MLINE_JUSTIFICATION` | Integer | MLINE 对正（0/1/2） |
| `MLINE_SCALE` | Double | MLINE 比例因子 |
| `IMAGE_PATH` | String | 图像文件路径（从 IMAGEDEF 提取） |
| `IMAGE_DEF_HANDLE` | String | IMAGEDEF 对象句柄 |
| `WIPEOUT` | Boolean | 遮罩实体标志 |
| `LEADER_ARROW_TYPE` | Integer | 引线箭头类型（code 71） |
| `LEADER_PATH_TYPE` | Integer | 引线路径类型（code 72） |

### 依赖变更

- 新增运行时依赖：`org.xerial:sqlite-jdbc:3.46.0.0`（GeoPackage 输出，纯 Java 无本地库）

### 测试（新增 17 个）

**方向 D（4 个）**
- `mlineHandler_shouldProduceLineStringWithStyle`
- `wipeoutHandler_shouldProduceBoundaryPolygon`
- `imageHandler_shouldProduceBoundingPolygon`
- `toleranceHandler_shouldProducePointWithText`

**方向 B（5 个）**
- `entityIndex_bboxQuery_shouldReturnIntersecting`
- `entityIndex_byLayer_shouldFilterCorrectly`
- `entityIndex_byType_shouldFilterCorrectly`
- `entityIndex_query_withLayerAndTypeFilter`
- `parseResult_index_shouldBeLazyAndConsistent`

**方向 C（5 个）**
- `dxfWriter_dimension_r2007_shouldProduceDimensionEntity`
- `dxfWriter_dimension_r12_shouldProduceDimensionEntity`
- `dxfWriter_leader_r12_shouldProduceLeaderEntity`
- `dxfWriter_leader_r2007_shouldProduceLeaderEntity`
- `dxfWriter_multileader_r2007_degradesToLeader`
- `dxfWriter_mtext_withWidth_shouldWriteCode41`

**方向 A（4 个）**
- `geoPackageWriter_point_shouldWriteGpkgFile`
- `geoPackageWriter_multiGeomTypes_shouldWriteSeparateTables`
- `geoPackageWriter_crs_shouldWriteSrsEntry`
- `geoPackageWriter_geomBlob_shouldHaveGpMagicBytes`

---

## [1.4.0] - 2026-05-22

### 新增

**3D Shapefile 输出（PointZ / PolylineZ / PolygonZ）**
- `ShapefileWriter` 自动检测实体几何中的 Z 值：任意坐标 Z 非 NaN 时，输出 Shape Type 11（PointZ）/ 13（PolylineZ）/ 15（PolygonZ），完整保留高程数据；无 Z 时退回 2D。
- 新增 `ShapefileWriteConfig.ShapeDimension` 枚举（`AUTO` / `XY` / `XYZ`），默认 `AUTO`。可通过 `.dimension(ShapeDimension.XY)` 强制 2D 输出，`.dimension(ShapeDimension.XYZ)` 强制 3D。
- SHP 文件头 Z range（bytes 68–83）和 PolylineZ/PolygonZ 记录中的 Z range 字段均正确写出。

**Shapefile PRJ 内置 WKT 大幅扩充**
- 新增 CGCS2000 3° 高斯克吕格投影带（EPSG:4534–4554，CM 75°–135°，覆盖全国 21 个分带），写出完整 `PROJCS[...]` WKT，QGIS / ArcGIS 可直接识别。
- 新增 WGS84 / UTM 区带（EPSG:32644–32654，zone 44N–54N，覆盖中国境内常用 UTM 分带）。
- 合计内置 WKT：35 个 EPSG 代号（原 2 个）。

**MULTILEADER 解析**
- 新增 `MultiLeaderHandler`，解析多重引线顶点序列为 JTS `LineString`。
- 支持 code 304（MText 内容，含格式码清洗）和 code 1（普通文字）提取，存入 `text` 属性。
- `EntityDispatcher` 中 MULTILEADER 由 `SKIP` 升级为真实解析。

**SPI 自定义实体处理器**
- 新增 `EntityHandlerProvider` 公开接口，支持通过 Java `ServiceLoader` 机制注入自定义 handler。
- 第三方 JAR 在 `META-INF/services/com.nanodxf.entity.EntityHandlerProvider` 中声明实现类即可在解析器启动时自动注册，同名类型将覆盖内置实现。

### 修复

- **流式 API `IOException` 被静默吞掉**：`EntitiesParser.spliterator()` 捕获到 `IOException` 时，原来返回 `null`（视为正常结束），现改为包装为 `UncheckedIOException` 抛出，调用方可感知文件读取错误。

### 测试（新增 7 个）

- `shapefileWriter_3d_pointZ_shouldWriteShapeType11`
- `shapefileWriter_3d_polylineZ_shouldWriteShapeType13`
- `shapefileWriter_3d_auto_fallsBackTo2d_whenNoZ`
- `shapefileWriter_3d_forceDimension_xy_ignoresZ`
- `shapefileWriter_prj_knownEpsg_shouldWriteWkt`
- `multiLeaderHandler_shouldProduceLineStringWithText`
- `entityDispatcher_spi_shouldLoadFromServiceLoader`

---

## [1.3.1] - 2026-05-22

### 修复

- **`ShapefileWriter` 空实体 shape type 错误**：实体列表为空或所有几何为 null 时，`detectDominantShapeType` 因 `0>=0` 误判返回 Shape Type 5（POLYGON）；已修复为正确返回 Shape Type 0（NULL）。
- **`ShapefileWriter.writePRJ` 仅写注释**：原实现向 `.prj` 写出 `# CRS: ...` 注释，任何 GIS 工具均无法解析为坐标系；现改为：用户传入 WKT 字符串时直接写入，传入 `EPSG:4326`/`EPSG:4490` 时写出内置 WKT，其余未知代号退回注释。`.prj` 已可被 QGIS / ArcGIS 等工具正确识别。
- **`ShapefileWriteConfig.coordinateDecimalPlaces` 未被使用**：Shapefile 写出器改为根据该配置项动态计算 `ELEVATION` 字段长度与小数位（原硬编码 `N10.4`；默认值不变，自定义时生效）。
- **`DXFWriter.writeArcR2000` 缺少零弧检查**：补充 `startAngle ≈ endAngle` 时跳过写出，与 R12 路径行为保持一致。
- **`DXFWriter` R12 路径写出 ELLIPSE / SPLINE 不符规范**：R12（AC1009）规范不含 ELLIPSE 和 SPLINE 实体；已将 R12 路径改为：ELLIPSE 离散化为 72 段 POLYLINE 折线近似（参数方程采样，5° 精度），SPLINE 直接使用已离散化的 LineString 写出为 POLYLINE。R2007 路径不受影响，仍写出原生 SPLINE 实体。

---

## [1.3.0] - 2026-05-21

### 新增

**写出实体类型扩充（方向 A）**
- `ELLIPSE` 写出：type=`ELLIPSE` + geometry=`Point`（圆心）+ properties `{majorAxisX, majorAxisY, axisRatio, startAngle, endAngle}` → DXF ELLIPSE。R12 / R2007 双路径。
- `SOLID` 写出：type=`SOLID` + geometry=`Polygon`（4 顶点）或 `LinearRing` → DXF SOLID，自动处理蝴蝶结顶点顺序。
- `3DFACE` 写出：type=`3DFACE` + geometry=`LinearRing`（3~4 顶点）→ DXF 3DFACE，edge 可见性标志默认全可见。
- `SPLINE` 写出：type=`SPLINE` + geometry=`LineString` + `controlPoints` 属性 → DXF SPLINE（三次样条，自动生成 clamped uniform 节点向量）。无控制点时降级为 LWPOLYLINE。

**解析增强（方向 C）**
- `LEADER` 解析：新增 `LeaderHandler`，将引线顶点序列解析为 JTS `LineString`，替代原来的 `SKIP`。
- `DIMENSION` 增强：新增提取 code 42（实测值 `dimensionValue`）、code 13/23/33（`dimPoint1`）、code 14/24/34（`dimPoint2`）、code 50（`dimRotation`）。
- `SPLINE` 增强：解析时额外将控制点列表（`List<double[]>`）存入 properties `controlPoints`，支持写出时往返还原为 DXF SPLINE。

**流式解析 API（方向 D）**
- `CADParser.parseStream(Path)` 新方法：两阶段策略（快速预解析 BLOCKS/TABLES → 惰性流出 ENTITIES），返回 `Stream<CADEntity>`，大文件内存友好。流持有文件句柄，必须在 try-with-resources 中使用。

**Shapefile 输出（方向 E）**
- `ShapefileWriter`：纯 Java 实现（无额外依赖），输出 `.shp`（几何）+ `.shx`（索引）+ `.dbf`（属性）+ `.prj`（坐标系说明）。
- 几何类型映射：`Point` → Shape Type 1，`LineString/MultiLineString` → Shape Type 3，`Polygon/MultiPolygon` → Shape Type 5；Shapefile 外环 CCW / 内环 CW 自动纠正。
- DBF 属性字段：`LAYER`(C64)、`ETYPE`(C16)、`TEXT`(C254)、`FEAT_CODE`(C32)、`FEAT_TYPE`(C64)、`COLOR`(N4)、`ELEVATION`(N10.4)。
- `ShapefileWriteConfig`（Builder 模式）：`crs`、`encoding`、`coordinateDecimalPlaces`。

**新增 EntityProperty 常量（v1.3.0）**
- `MAJOR_AXIS_X` / `MAJOR_AXIS_Y`：ELLIPSE 长轴端点向量分量
- `AXIS_RATIO`：ELLIPSE 短轴与长轴之比
- `DIMENSION_VALUE`：DIMENSION 实测值（code 42）
- `DIMENSION_TYPE`：DIMENSION 类型标志（code 70）
- `DIM_POINT1` / `DIM_POINT2`：DIMENSION 第一/第二定义点
- `DIM_ROTATION`：DIMENSION 旋转角度（code 50，度）
- `CONTROL_POINTS`：SPLINE 控制点列表

### 修复

- **`parseStream()` 单位换算缺失**：Phase 1（HEADER 解析）完成后预计算换算系数，用 `map(scaleEntity)` 逐实体换算，与 `parse()` 行为一致
- **SPLINE 控制点不足时写出无效节点向量**：三次样条要求控制点 ≥ `degree+1 = 4`，不足时改降级为 LWPOLYLINE（原阈值 ≥ 2 过宽）
- **`DimensionHandler` 属性键字面量**：`"dimRotation"` 改为 `EntityProperty.DIM_ROTATION` 常量，消除拼写风险

### 测试（新增 13 个）

**功能测试（10 个）**
- `dxfWriter_solid_shouldProduceSolidEntity`
- `dxfWriter_3dface_shouldProduceFaceEntity`
- `dxfWriter_ellipse_shouldProduceEllipseEntity`
- `dxfWriter_spline_withControlPoints_shouldProduceSplineEntity`
- `dxfWriter_spline_withoutControlPoints_fallsBackToLwPolyline`
- `dimensionHandler_shouldExtractMeasurementValue`
- `leaderHandler_shouldProduceLineStringGeometry`
- `splineHandler_shouldStoreControlPoints`
- `parseStream_shouldReturnSameEntitiesAsParseResult`
- `parseStream_shouldSupportFilter`

**Bug 修复验证（3 个）**
- `parseStream_shouldApplyUnitConversion`
- `dxfWriter_spline_withInsufficientControlPoints_fallsBackToLwPolyline`
- `generateComplexShapefile`（Shapefile 样例集成测试）

---

## [1.2.1] - 2026-05-21

### 修复

- **HATCH 路径计数 bug**：预过滤无效环（顶点数 < 2）后再写 code 91，防止路径总数与实际写出数量不匹配导致 DXF 结构损坏
- **HATCH solid fill flag**：code 70 改为随 `hatchPattern` 动态决定（`SOLID` = 1，其他图案 = 0）
- **HATCH 内环路径类型**：路径类型从 16（Outermost）改为 0（内边界），消除 LibreCAD/FreeCAD 误判风险
- **ARC 零长度弧校验**：`startAngle == endAngle` 时跳过写出，防止静默产生无意义弧
- **INSERT scale 写出一致性**：R2007 路径与 R12 保持一致，缩放因子为默认值 1.0 时不写出冗余 group code
- **`computeExtent` 包围盒**：纳入块内实体坐标，修复含块定义时 `$EXTMIN/$EXTMAX` 偏小的问题
- **`write()` null 参数防御**：公开 API 入口增加 `Objects.requireNonNull`，传入 null 时给出明确错误而非 NPE
- **`EntityProperty.ROTATION` 注释**：更正旋转方向描述（逆时针为正，与 DXF code 50 标准一致）

### 优化

- **`fmt()` 格式串缓存**：预计算 `fmtPattern` 字段，大文件写出时减少字符串分配

### 文档

- `CADEntity.Types` 表格：补全 ARC / CIRCLE / HATCH / INSERT 的写出列说明
- `CADBlock`：增加非线程安全说明
- `DXFVersion`：增加写出路径限制说明（R2000/R2004 走 R2007 结构）
- `CADEntity`：新增 `getGeometry()` JavaBean 风格别名方法

### 构建

- `pom.xml`：移除含占位符的 `distributionManagement` 块
- `pom.xml`：`doclint` 从 `none` 改为 `html,reference`，保留有效 Javadoc 检查

### 测试（新增 5 个）

- `dxfWriter_hatch_withHole_roundTrip`：验证 HATCH 含洞写出后洞数量正确
- `dxfWriter_arc_angleRoundTrip`：验证 ARC 起终角度写出正确
- `dxfWriter_mtext_roundTrip`：MTEXT 写出后解析回读内容验证
- `dxfWriter_insertWithBlock_r2007_roundTrip`：INSERT 展开后实体存在验证
- `dxfWriter_write_nullArguments_shouldThrow`：null 参数防御验证

---

## [1.2.0] - 2026-05-20

### 新增

**写出实体类型扩充**
- `ARC` 写出：type=`ARC` + geometry=`Point`（圆心）+ properties `{radius, startAngle, endAngle}` → DXF ARC。R2007 子类标记 `AcDbCircle` + `AcDbArc`；geometry 为 LineString 时回退为 LWPOLYLINE
- `CIRCLE` 写出：type=`CIRCLE` + geometry=`Point`（圆心）+ property `radius` → DXF CIRCLE；geometry 为 LinearRing 时回退为 LWPOLYLINE
- `HATCH` 写出：type=`HATCH` + geometry=`Polygon`/`MultiPolygon` → DXF HATCH（SOLID 填充），支持外环 + 洞，种子点取多边形内点。R12 降级为外环 LWPOLYLINE（无填充）
- `INSERT` 写出：type=`INSERT` + geometry=`Point`（插入点）+ properties `{blockName, scaleX, scaleY, scaleZ, rotation}` → DXF INSERT

**块定义写出 API**
- `DXFWriter.write(List<CADBlock> blocks, List<CADEntity> entities, Path path)` 新重载：块定义写入 BLOCKS 段，BLOCK_RECORD 表自动追加对应记录
- R12：块定义写在 ENTITIES 段内（`BLOCK...ENDBLK` 包围）
- R2007：块定义写在 BLOCKS 段，块内实体 owner handle 指向对应 BLOCK_RECORD
- 句柄分配：用户块 BLOCK_RECORD 从 `0x200` 起，BLOCK/ENDBLK 从 `0x210` 起，块内实体从 `0x300` 起

**图层属性扩展**
- LAYER 表新增线型（code 6）和线宽（code 370）写出
- 从实体 `lineType` property 读取图层线型，从 `lineWeight` property 读取线宽码（-3=ByLayer 默认）
- LTYPE 表自动收录图层引用的非标准线型（写出引用，不补充图案定义）

**XDATA 写出**
- 实体含 `xdata` property（`Map<String, List<XDataEntry>>`）时，在实体所有 group code 之后写出 XDATA
- 支持 CASS / EPS / MapGIS 等地物编码的 DXF 文件往返完整性

**新增 EntityProperty 常量（v1.2.0）**
- `RADIUS` / `START_ANGLE` / `END_ANGLE`：ARC / CIRCLE 几何参数
- `LINETYPE` / `LINEWEIGHT`：图层线型与线宽
- `HATCH_PATTERN`：HATCH 填充图案名
- `SCALE_X` / `SCALE_Y` / `SCALE_Z`：INSERT 缩放因子

---

## [1.1.0] - 2026-05-20

### 新增

**DXF 写出功能**
- `DXFWriter`：将 `CADEntity` 列表序列化为 DXF ASCII 文件
  - R12 路径：最兼容格式，无子类标记、无 owner handle，适合 AutoCAD R12+ / QGIS / LibreCAD
  - R2007 路径：完整格式，含 HEADER、CLASSES、TABLES、BLOCKS、ENTITIES、OBJECTS 全段，通过浩辰CAD（GstarCAD）验证
  - 支持几何类型：`Point` → POINT，`LineString`（2点）→ LINE，`LineString`（多点）→ LWPOLYLINE，`LinearRing` → LWPOLYLINE（闭合），`Polygon` → 外环 + 各洞 LWPOLYLINE，`GeometryCollection` → 展开
  - 支持实体属性：`colorAci`（ACI 颜色）、`colorRgb`（True Color，R2004+）、`text`（文字内容）、`height`（文字高度）、`rotation`（旋转角度）
- `DXFWriteConfig`（Builder 模式）：版本（`R12 / R2007`）、编码（自动或手动）、坐标小数位数（0~15）
- `CADEntity.Types`：DXF 实体类型字符串常量（`LINE / ARC / CIRCLE / ELLIPSE / POINT / LWPOLYLINE / POLYLINE / SPLINE / TEXT / MTEXT / HATCH / INSERT / DIMENSION` 等），消除调用方魔法字符串
- `AciColor`：ACI 颜色命名常量（标准色 1-9、`BYLAYER` / `BYBLOCK`、常用扩展别名），替代测绘代码中的裸整数
- `EntityProperty`：`CADEntity.getProperties()` 属性键常量（`COLOR_ACI / TEXT / HEIGHT / ELEVATION / FEATURE_CODE` 等 14 个键），消除属性访问中的魔法字符串
- `InsUnit`：DXF `$INSUNITS` 单位码常量（`METERS=6 / MILLIMETERS=4 / FEET=2` 等）+ `toMeters()` 换算工具方法
- `output.LineTypeName`：AutoCAD 标准线型名称常量（`CONTINUOUS / DASHED / CENTER / HIDDEN / PHANTOM` 等）

**浩辰CAD（R2007）兼容性保障**
- TABLES 段写出 VPORT（含 `*Active` 记录）、ByBlock/ByLayer/Continuous LTYPE、VIEW、UCS、DIMSTYLE（Standard）等完整表集合
- OBJECTS 段写出 ACAD_LAYOUT 字典链 + Layout1/Model LAYOUT 对象
- BLOCK_RECORD 写出 `340` 硬指针（→ LAYOUT 对象）
- 图层颜色取该层首个实体的 `colorAci`，图层列表与实体颜色一致
- 极大/极小值（如 LAYOUT 边界 ±1e20）使用科学计数法（`%.15E`），避免浮点格式异常

### 修复
- LAYOUT 对象 `±1e20` 边界坐标格式错误（`%.4f` 产生 26 字符长字符串）→ 改为 `1.000000000000000E+20`

---

## [1.0.0] - 2026-05-19

首个正式发布版本。完整实现了面向 GIS / 测绘场景的 DXF 解析链路。

### 新增

**核心解析链路**
- `DXFReader`：group code 流读取、UTF-8 BOM / juniversalchardet / GBK 三级编码检测、`pushBack` 回退
- `SectionDispatcher`：HEADER / TABLES / BLOCKS / ENTITIES / OBJECTS 段分发，未知段静默跳过
- `HeaderParser`：`$ACADVER`（版本）、`$INSUNITS`（单位）、`$MEASUREMENT`、`$CONTOURINTERVAL`
- `TablesParser`：LAYER（名称、ACI 颜色、可见性、线型）、STYLE（字体样式）、LTYPE（线型）
- `BlocksParser`：块定义解析；块内 INSERT 存为占位实体（不展开），待 ENTITIES 阶段完整展开
- `EntitiesParser`：实体分发、颜色富化（True Color > ACI > BYLAYER）、XDATA 富化、图纸空间过滤
- `ObjectsParser`：OBJECTS 段基础扫描，handle → 属性映射存入 `ctx.objectData`
- `PaperSpaceFilter`：code 67=1 实体过滤，确保只输出模型空间数据

**实体 Handler（15 种）**
- `LineHandler`：LINE，零长度自动跳过
- `ArcHandler`：ARC，弦高误差离散化
- `CircleHandler`：CIRCLE → 闭合 LinearRing
- `EllipseHandler`：ELLIPSE（含椭圆弧），参数方程离散化
- `PointHandler`：POINT，保留 Z 高程为 `elevation` 属性
- `TextHandler`：TEXT，读取对齐点与文字内容
- `MTextHandler`：MTEXT，调用 MTextCleaner 清洗格式码
- `LWPolylineHandler`：LWPOLYLINE，elevation（code 38）赋给所有顶点 Z，bulge 段圆弧离散化，闭合生成 LinearRing
- `PolylineHandler`：POLYLINE + VERTEX + SEQEND，支持 3D 折线与闭合标志
- `SplineHandler`：SPLINE，de Boor B 样条算法离散化（均匀参数采样）
- `HatchHandler`：HATCH，多边界路径解析，外环/洞分离，JTS Polygon（含多洞）
- `InsertHandler`：INSERT 块递归展开，仿射变换（缩放→旋转→平移），路径集合循环引用检测，ATTRIB 属性注入
- `SolidHandler`：SOLID → 4 顶点 Polygon
- `ThreeDFaceHandler`：3DFACE → 闭合 LinearRing（5 点）
- `DimensionHandler`：DIMENSION → 插入点 Point

**几何工具**
- `GeometryBuilder`：统一 `GeometryFactory`（FLOATING 精度模型，SRID=0）
- `Discretizer`：圆弧（弦高误差）、bulge 凸度、B 样条（de Boor）离散化
- `GeometryValidator`：DP 简化去重复顶点 + JTS `GeometryFixer` 自相交修复
- `AciColorTable`：ACI 1~9 标准色 + 10~249 调色板映射（HSV 推算）

**属性与输出**
- `MTextCleaner`：MTEXT 嵌套花括号格式码清洗、`\P` / `\~`、`%%d` / `%%p` / `%%c`、`\U+XXXX` Unicode
- `XDataParser`：CASS / EPSW / MAPMATRIX / MAPGIS / SUPERMAP 地物编码提取
- `FeatureCodeRegistry`：约 80 条 GB/T 20257 地物编码映射（房屋、道路、水系、植被、控制点等）
- `GeoJsonSerializer`：FeatureCollection 输出，坐标精度可配，CRS 标注，大坐标浮点噪声抑制，`escapeJson` 公开工具方法
- `CADLayer`：ACI 颜色号自动映射 RGB（BYLAYER 继承链路）

**公开 API**
- `CADParser`：主入口，支持 `parse(Path)` 与 `parse(Reader)`
- `ParseConfig`（Builder）：`crs`、`arcTolerance`、`coordinateDecimalPlaces`，`build()` 时参数校验
- `ParseResult`：`entities`、`errors`、`stats`、`metadata`
- `ParseStats`（record）：`parseMs`、`entityCount`、`errorCount`、`warningCount`
- `ParseError`：`level`（FATAL / WARN / INFO）、`entityType`、`handle`、`message`
- `EntityHandler`（接口）：`List<CADEntity> handle(EntityBuffer, DXFContext)`，支持 SPI 扩展

### 技术规格

- Java 17+，Maven 构建
- 运行时依赖：JTS 1.19.0、juniversalchardet 1.0.3
- 测试：JUnit 5.10.2 + AssertJ 3.24.2，24 个测试用例

---

## [0.1.0-SNAPSHOT] — 开发阶段记录

以下为开发过程中的阶段性里程碑，供参考。

### Phase 1（基础骨架）
- DXFReader + 编码检测 + GroupCodePair record
- HeaderParser、TablesParser、PaperSpaceFilter
- LINE / CIRCLE / ARC / POINT / TEXT / LWPOLYLINE 六种基础实体

### Phase 2（复杂实体）
- MTEXT（MTextCleaner 嵌套花括号清洗）
- POLYLINE + VERTEX + SEQEND
- INSERT + ATTRIB（EntityBuffer.children 机制）
- SPLINE（de Boor 算法）
- HATCH（外环 + 洞）
- ELLIPSE / 3DFACE / SOLID / DIMENSION

### Phase 3（属性与输出）
- XDATA 解析 + 多软件地物编码提取
- FeatureCodeRegistry（GB/T 20257）
- 颜色富化（True Color > ACI > BYLAYER）
- GeoJsonSerializer
- OBJECTS 段基础扫描
- 错误分级收集

### Phase 4（INSERT 展开 + 测试收尾）
- InsertHandler 完整实现：递归展开、GeometryTransformer 仿射变换、路径集合循环检测
- BlocksParser：块内 INSERT 占位策略
- BYLAYER 颜色继承（CADLayer.setColorNumber 自动映射 RGB）
- Phase 4 容错测试：截断文件、循环块引用、未知 SECTION、零长度线
- 性能基线测试（5000 实体 < 5s）
- 代码审查：ParseStats warningCount 修正、Discretizer deBoor 防越界加固
- 版本发布：1.0.0
