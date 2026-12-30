# 风神助手

## 定位

东风风神车机助手，首个目标为皓瀚（Android 11，1440×1920，density 160）。单模块、单进程，不做跨车型适配框架。

## 技术栈

- Kotlin：使用 AGP 9 内置 Kotlin 2.2.10，不单独应用 `org.jetbrains.kotlin.android`
- AGP 9.5.3 / Gradle 9.9.4 / JDK 17
- compileSdk 37 / targetSdk 35 / minSdk 30
- UI：XML + ViewBinding + Material Components 3
- 异步：Coroutines + Flow/StateFlow；存储：DataStore Preferences
- 依赖注入：手写 `AppGraph`
- 后台：单 `AssistantService` 前台服务 + `BOOT_COMPLETED`

## 目录

- `app/`：Application、服务、广播接收器、AppGraph
- `core/`：模块接口与公共能力
- `feature/`：`home`、`apps`、`files`、`floatball`、`shortcuts`、`adb`、`settings`、`update`，按功能拆分

## 构建与运行

- JDK：17，命令行要求 `JAVA_HOME` 指向本机 JDK 17；Android Studio 使用 Gradle JVM criteria 17
- SDK：路径写在本机 `local.properties`，不入库
- 构建命令：

```powershell
.\gradlew.bat :app:assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## 设计与交互

- 视觉遵循 Material 3 语义颜色、字体层级和组件状态，深浅两套 token 由应用设置中的主题控制，不跟随系统昼夜
- 颜色、字号、间距、圆角、控件尺寸集中在资源文件；页面不写死色值，不逐处重复内联样式
- 车机画布 `1440×1920`、density 160：大字号、高对比、触控目标不小于 76dp；状态栏和底部栏由系统 Insets 避让，页面使用常规底部留白 `space_page_bottom`
- 应用首页是功能宫格，每个格子对应一个独立功能模块，点击进入该功能内容页；全局主题与权限放在“设置”模块
- 功能页使用 ViewModel + UiState + 单向数据流；Activity 只渲染状态、发事件
- 页面与组件样式统一遵循 `docs/UI_STYLE.md`，新增页面先复用其中的 token、样式和交互约定
- `AssistantService` 是模块启停唯一执行者；UI 只改设置，不直接 `stopService`
- 悬浮球单击展开快捷菜单，拖动吸边并持久化位置，点外部关闭

## 注释

- 代码注释用中文，只解释“为什么”和约束，不复述代码
- 关键类、权限状态机、服务生命周期、车机常量、平台特殊限制必须写注释
- 不对显而易见的赋值和分支写注释，不写 `TODO` 占位

## 精简原则

- 非必要不做兼容：只支持当前目标设备和系统版本，不写低版本分支和兼容层
- 没有用到的代码、资源、样式、依赖直接删除，不保留“以后可能用”的占位

## 约束

- 修改前先给方案并等确认；不自动 `git commit` / `git push`
- 版本发布遵循 `docs/RELEASE.md`；发版前必须确认工作区干净，有未提交内容先提示用户提交；打 tag、推送版本提交或创建 Release 前必须输出发布确认单并等待用户明确确认；发布清单和更新内容只写程序变更，不写文档类变更
- 不引入未约定的框架（Compose、Hilt、Room、RxJava 等）
- 不提交 `local.properties`、keystore、构建产物
- 文档只写结论，不写过程记录
