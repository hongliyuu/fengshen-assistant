# 风神助手

面向东风风神皓瀚车机的 Android 工具应用，包名 `com.fengshen.assistant`。通过车机本机 ADB 通道提供应用管理、文件管理、悬浮球快捷菜单等能力。

## 适用环境

- 车机：东风风神皓瀚车机，Android 11
- 分辨率：1440×1920，density 160
- 本机无线 ADB 端口 `127.0.0.1:5555` 可用
- 开发环境：JDK 17、Android SDK `android-37.0`、Gradle Wrapper

## 功能

- **应用管理**：按全部、个人应用、系统应用、服务插件分类展示；支持搜索、启动、强行停止、清除数据、卸载、提取安装包、查看组件与内存占用；支持开机自启、悬浮窗、后台运行、待机白名单、无障碍服务、存储占用与清除缓存配置。
- **文件管理**：浏览内部存储、外部存储和根目录；支持多选、递归搜索、新建文件夹、重命名、删除、打开文件和安装 APK；支持内部存储与外部存储的局域网网页互传。
- **悬浮球**：全局悬浮显示，支持单击展开快捷菜单、拖动吸边、大小和透明度调整；提供小白点、风神、蓝星、墨点四种样式；快捷菜单支持 3×3 分页、拖动排序、最多 90 项，内置设置、主页、返回入口。
- **ADB 管理**：只读查看本机无线 ADB 状态、局域网连接命令、权限状态，并可直接执行 shell 命令。
- **设置与更新**：应用主题切换（浅色/深色）、字体大小设置和应用内在线更新。

## 开启并持久化本机 ADB

首次安装前需要先开启车机 ADB，并写入持久属性，保证重启后 `127.0.0.1:5555` 仍然可用：

```powershell
adb root
adb shell setprop persist.adb.tcp.port 5555
adb shell "setprop service.adb.tcp.port ''"
adb shell sync
adb shell setprop ctl.restart adbd
```

重启 adbd 会断开当前 ADB 连接，等待片刻后重新连接即可。验证持久配置：

```powershell
adb shell getprop persist.adb.tcp.port
```

应输出 `5555`；`service.adb.tcp.port` 必须保持为空，避免覆盖持久端口。`persist.adb.tcp.port` 写入后车机重启仍会保留。

## 安装

从 GitHub Releases 下载正式安装包 `fengshen-assistant.apk`，通过 ADB 安装：

```powershell
adb install -r fengshen-assistant.apk
```

安装完成后在车机桌面或应用列表打开“风神助手”。

如果车机已有调试签名版本，首次安装正式签名包前需要卸载旧版本；之后使用同一签名可直接覆盖升级。

## 权限说明

应用声明开机自启、悬浮窗、前台服务、通知、网络和查询全部应用权限；普通权限随安装自动授予。

首次使用需要确保车机本机无线 ADB 端口 `5555` 已开启：

- 悬浮窗权限和无障碍服务由应用在首次启动时通过本机 ADB 自动授予。
- 如果自动授权失败，进入“ADB 管理”→“权限自检”查看状态并执行“补齐缺失权限”，或确认无线 ADB 已开启后重新打开应用。
- 无障碍服务用于悬浮球快捷菜单的返回操作，未开启时返回菜单项不可用。
- 未开启本机 ADB 时，应用管理等依赖 ADB 的功能不可用，悬浮球也无法自动获得悬浮窗权限。

## 使用说明

- **应用管理**中的权限项依赖本机 ADB。
- **悬浮球**默认位于状态栏与底部栏之间，可左右拖动并自动吸附边缘；车载触控下拖动阈值按车机场景调大，减少误触。
- **局域网互传**仅在内部存储或外部存储目录启动，根目录不支持；启动后按页面显示地址在浏览器访问，可按需展示二维码。

## 本地构建

环境要求：JDK 17、Android SDK 平台 `android-37.0`。Android SDK 路径通过项目根目录的 `local.properties` 配置，该文件不入库。

调试构建：

```powershell
.\gradlew.bat :app:assembleDebug
```

执行静态检查：

```powershell
.\gradlew.bat :app:lintDebug
```

本地正式构建需要在项目根目录创建不入库的 `keystore.properties`，并准备好对应签名文件：

```properties
storeFile=keystore/fengshen-assistant-release.jks
storePassword=你的密钥库密码
keyAlias=fengshen-assistant
keyPassword=你的密钥密码
```

构建正式包：

```powershell
.\gradlew.bat :app:assembleRelease
```

产物位于 `app\build\outputs\apk\release\fengshen-assistant-<versionName>.apk`。项目不提交签名文件、`keystore.properties`、`local.properties` 及构建产物。

## 自动构建与发布

主仓库使用 GitHub Actions 自动构建和发布：

- 推送附注标签 `vX.Y.Z` 自动执行版本校验、正式构建、签名校验、创建 GitHub Release 并上传 `fengshen-assistant.apk` 和 `update.json`。
- 手动触发 `workflow_dispatch` 只执行构建和校验并上传构建产物，不创建 Release。
- 正式签名通过 GitHub Secrets 临时还原，构建结束后自动清理。主仓库需要配置：
  - `RELEASE_KEYSTORE_BASE64`
  - `RELEASE_STORE_PASSWORD`
  - `RELEASE_KEY_ALIAS`
  - `RELEASE_KEY_PASSWORD`

标签注释中使用以 `- ` 开头的行描述更新内容：

```text
git tag -a v1.0.0 -m "v1.0.0" -m "- 修复某功能问题
- 优化某操作体验"
```

版本号规则、更新内容要求和发布流程见 [docs/RELEASE.md](docs/RELEASE.md)，界面规范见 [docs/UI_STYLE.md](docs/UI_STYLE.md)。

## License

[Apache-2.0](LICENSE)

Copyright 2026 hongliyuu
