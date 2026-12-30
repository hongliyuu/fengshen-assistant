# 风神助手 UI 规范

本规范是应用内 UI 实现的唯一依据。新增页面与组件必须先复用已有 token、样式和交互模式，确实需要新增时先补充本规范再落地。

## 1. 基础 Token

### 颜色

页面只使用 `colors.xml` 与 `values-night/colors.xml` 中的语义颜色，不写死色值，不添加页面专属临时色。

| 语义 | 用途 |
| --- | --- |
| `background` | 页面背景 |
| `surface` | 卡片背景 |
| `surface_variant` | 次级容器、普通胶囊、分段轨道 |
| `outline` | 卡片描边 |
| `text_primary` | 标题、正文主文字 |
| `text_secondary` | 副标题、辅助说明、未选中项 |
| `accent` | 选中项、主操作、强调文字 |
| `on_accent` | 强调色上的前景 |
| `accent_container` | 选中项浅色背景、图标容器 |
| `on_accent_container` | 图标容器内图标 |
| `error` | 错误与不可用提示 |

### 文字

统一使用 `TextAppearance.Fengshen.*`，字号统一从 `dimens.xml` 的 `text_*` 读取，不单独写死字号；字体档位由应用内配置控制，不跟随系统字体缩放。

- `PageTitle`：页面标题
- `DialogTitle`：弹窗标题
- `SectionLabel`：分组标题
- `CardTitle`：卡片、列表项主标题
- `Body`：副标题、辅助说明
- `Label`：按钮文字、页签文字、路径胶囊、行内操作
- `StyleLabel`：样式选项标签
- `Code`：ADB 命令输出等代码文本，使用等宽字体

字体档位：小 `0.95`、标准 `1.10`、大 `1.25`、超大 `1.45`，仅影响应用内页面和悬浮菜单。

输入框沿用 Material 默认输入样式，不在单个 `TextInputEditText` 中重复写死 `textSize`。

### 间距与尺寸

统一使用 `dimens.xml` 中的命名尺寸；页面内的局部间距按 4dp 倍数取值，并优先复用已有 token。

- 页面边距：左右 `space_page_horizontal`、顶部 `space_page_top`、可滚动页面底部 `space_page_bottom`
- 区块间距：`space_section`
- 卡片内边距：`space_card`
- 卡片与区块间距：`space_item_gap`
- 标题与副标题间距：`space_text_gap`
- 行上下内边距：`space_row_vertical`；卡片样式分组底部：`style_section_padding_bottom`
- 弹窗内容边距：`dialog_content_padding_horizontal`、`dialog_content_padding_top`
- 卡片圆角 `card_radius`、描边 `card_stroke`
- 分段轨道 `segment_radius`、分段选中项 `segment_item_radius`、分段高度 `segment_height`
- 分段页签动态尺寸：`segment_tab_padding_horizontal`、`segment_tab_icon_size`、`segment_tab_icon_gap`
- 路径胶囊 `file_pill_radius`、`file_pill_min_height`、`file_pill_padding_horizontal`、`path_chevron_size`、`path_chevron_gap`

## 2. 页面骨架

- 页面根布局使用 `@color/background`；可滚动页面沿用现有 `ScrollView` + `LinearLayout` 结构。
- 常规页头为「返回按钮 + 标题」：返回按钮使用 `Widget.Fengshen.BackButton`，标题使用 `PageTitle`，标题左侧间距 `8dp`。
- 首页无返回按钮；应用详情页允许「返回 + 应用图标 + 标题/包名」变体。
- 页面主内容与分组使用 `space_section`、`space_item_gap` 控制节奏，不手写零散大间距。
- 分割线使用通栏 `1dp`、颜色 `outline`，不使用与文字对齐的短分割线。

## 3. 分段页签与路径

### 页面顶部分段页签

- 外层统一使用 `style="@style/Widget.Fengshen.SegmentTrack"`：`bg_segment_track` 背景、`4dp` 内边距、横向排列。
- 距离页面标题统一 `24dp`，横向铺满屏幕。
- 子项等宽 `layout_weight="1"`，使用 `Widget.Fengshen.SegmentTab`：高度 `segment_height`、文字 `Label`。
- 选中项背景 `bg_segment_selected`，文字与图标为 `accent`；未选中项无背景，文字与图标为 `text_secondary`。
- 默认纯文字；只有表达存储位置等明确语义时才加 `20dp` 图标，图标颜色与文字一致。
- 页签项固定时一次渲染完整列表，不依赖滚动容器。

### 设置卡片内联分段

- 复用 `Widget.Fengshen.SegmentTrack`，宽度按内容 `wrap_content`。
- 子项复用 `Widget.Fengshen.SegmentTab`，横向内边距使用 `theme_option_padding_horizontal`。

### 路径面包屑

路径栏是独立组件，不与顶部分段页签混用样式。

- 每个路径层级为 `40dp` 高、`20dp` 圆角、左右 `14dp` 内边距的胶囊。
- 普通路径层级使用 `bg_pill_normal` 与 `text_secondary`，可点击跳转。
- 当前路径使用 `bg_pill_selected` 与 `accent`，不可点击。
- 层级之间使用 `16dp` 右箭头 `ic_chevron_right`，颜色 `text_secondary`。
- 超长路径横向滚动并自动滚到最右侧当前目录。

## 4. 按钮

| 样式 | 规格 | 使用场景 |
| --- | --- | --- |
| `Widget.Fengshen.Button` | `72dp` 高、`16sp`、`20dp` 圆角、实心 | 页面或卡片内主操作 |
| `Widget.Fengshen.Button.Outlined` | `72dp` 高、`16sp`、`20dp` 圆角、描边 | 操作卡片内标准操作 |
| `Widget.Fengshen.Button.Toolbar` | `56dp` 高、`@dimen/text_button`、`16dp` 圆角、描边 | 页面/列表工具栏操作 |
| `Widget.Fengshen.ActionButton` | `56dp` 高、`@dimen/text_button`、文字按钮、左右 `12dp` 内边距 | 多选栏、取消、粘贴等行内操作 |

- 同一操作组内按钮样式必须一致。
- 图标按钮默认使用现有 `ic_*` 资源，颜色引用语义颜色。
- 不新建临时按钮样式，不使用整行铺满的单个小按钮替代同组按钮。

## 5. 卡片、列表与控件

- 普通容器使用 `Widget.Fengshen.Card`：`surface` 背景、`outline` 描边、`card_radius` 圆角、零阴影。
- 悬浮面板使用 `Widget.Fengshen.PanelCard`。
- 图标容器使用 `Widget.Fengshen.IconContainer`，图标颜色使用 `Widget.Fengshen.RowIcon`；首页宫格使用 `HomeIconContainer`。
列表行按场景分为三类，不跨场景随意改高度和图标尺寸：

| 类型 | 行规格 | 图标 | 文字间距 | 典型页面 |
| --- | --- | --- | --- | --- |
| 设置行 | `SettingsRow`，最小高度 `row_min_height`，左右 `space_card`，上下 `space_row_vertical` | `icon_container` 容器 + `icon_size` 图标 | `24dp` | 设置、悬浮球设置、应用详情 |
| 紧凑列表行 | 最小高度 `shortcut_row_min_height`，左右 `8dp` | `shortcut_icon_container` + `shortcut_icon` | `16–20dp` | 文件管理、应用管理、快捷菜单管理 |
| 明细/组件行 | 上下 `10dp` 内边距 | 无图标容器 | `12–16dp` | 存储占用、应用组件 |

- 行标题统一使用 `CardTitle`，副标题统一使用 `Body`。
- 设置页开关统一使用 `Widget.Fengshen.SettingsSwitch`，禁用态与开启/关闭态颜色由资源控制，不通过整行压暗表达不可用。
- 搜索框使用 Material `TextInputLayout` + `TextInputEditText`，需要清空能力时设置 `app:endIconMode="clear_text"`。
- 弹窗统一使用 `MaterialAlertDialogBuilder`；结果提示使用短 Toast 或页面内错误文案。
- 局域网互传弹窗：内容区使用 `dialog_content_padding_horizontal` / `dialog_content_padding_top`；未启动只显示共享目录和「启动互传」主按钮，启动后显示访问地址、「显示二维码」与「停止互传」按钮；二维码不常驻，通过二级弹窗按需展示。

## 6. 交互约定

- 列表多选只通过长按进入，不提供独立多选按钮；选择栏使用 `ActionButton`。
- 页面刷新优先依赖 `onResume`、生命周期回调或数据变更自动刷新，不默认增加刷新按钮。
- 搜索按页面密度选择模式：应用管理使用常驻搜索框；文件管理使用「搜索」按钮触发搜索栏。
- 文件管理搜索当前目录递归、子串模糊匹配且不区分大小写。
- 文件管理顶部固定显示内部存储、根目录、外部存储；外部存储未挂载时保留页签，点击提示未检测到外部存储。
- 交互状态变化通过 UiState 单向驱动，Activity 只渲染和转发事件。

## 7. 实现与检查清单

- 颜色、文字、间距、圆角、控件尺寸来自资源文件或既有 style，不在布局和 Kotlin 中随手写内联值。
- 代码动态创建的页签、路径胶囊、弹窗容器等，尺寸必须通过 `resources.getDimensionPixelSize(R.dimen.*)` 读取 `dimens.xml`，禁止在 Activity 中写 `dp(...)` 常量。
- 新增页面先检查是否可复用 `SegmentTrack`、`SegmentTab`、`Button.*`、`ActionButton`、`Card`、`SettingsRow`。
- 同一视觉组件只保留一套实现；页面差异通过变体或参数表达，不复制一套新样式。
- 新增组件或变体同步更新本规范；无引用的代码、颜色、drawable、字符串在提交前删除。
- 修改后验证 `:app:assembleDebug` 与 `:app:lintDebug`，涉及界面时同时检查浅色/深色主题和实际布局效果。
