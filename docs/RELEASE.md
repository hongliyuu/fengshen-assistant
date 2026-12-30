# 版本发布规范

本规范约束主仓库 `fengshen-assistant` 的版本发布，源码、版本号、标签和 GitHub Release 资产统一在主仓库维护。

## 版本号规则

- 版本号唯一来源为 `app/build.gradle.kts` 中的 `versionCode` 和 `versionName`。
- 每次发布 `versionCode` 递增 1，`versionName` 使用 `X.Y.Z` 形式。
- 使用附注标签 `vX.Y.Z`，标签名必须与 `versionName` 完全一致。
- 标签必须指向该版本提交；已发布标签不得移动、删除或覆盖。
- 标签之后如果还有未发版提交，下次发布必须先递增版本号。

## 仓库与资产

- 主仓库 `fengshen-assistant` 保存源码、版本号、标签和 GitHub Release 资产。
- Release 资产固定为 `fengshen-assistant.apk` 和 `update.json`，文件名不随版本变化。
- 应用从 `releases/latest/download/update.json` 读取更新清单。

## 更新内容要求

- 更新内容面向普通用户，只描述用户可感知的功能或行为变化。
- 禁止出现专业术语、内部实现名词、类名、方法名、接口名、协议名、配置项或调试细节，例如 `Insets`、`DataStore`、`Activity`、`API`、`JSON`、`SHA-256`、`root`、`ADB`、硬编码、提交哈希等。
- 版本号、SHA-256 等技术校验信息只保留在发布确认单内部，不写入 `update.json` 的 `changelog` 和 GitHub Release 说明。
- 文档、规范、README、发布流程等非程序变更不写入更新内容。

## 自动构建与发布

- 工作流文件：`.github/workflows/release.yml`。
- 推送 `vX.Y.Z` 标签自动执行版本校验、正式构建、签名校验，创建 GitHub Release 并上传 `fengshen-assistant.apk` 和 `update.json`。
- `workflow_dispatch` 手动触发只执行构建、版本和签名校验并上传构建产物，不创建 Release。
- 正式签名文件和 `keystore.properties` 不得提交到仓库；工作流通过 GitHub Secrets 临时还原签名，构建结束后清理。
- 主仓库需要配置 4 个签名 Secret：
  - `RELEASE_KEYSTORE_BASE64`
  - `RELEASE_STORE_PASSWORD`
  - `RELEASE_KEY_ALIAS`
  - `RELEASE_KEY_PASSWORD`
- 标签注释中使用以 `- ` 开头的行作为更新内容，示例：

```text
git tag -a v1.0.0 -m "v1.0.0" -m "- 修复某功能问题
- 优化某操作体验"
```

- 工作流只读取标签注释中以 `- ` 开头的行，生成 `changelog` 和 GitHub Release 说明。
- 同名标签或 Release 已存在时工作流直接失败，不覆盖已发布版本。

## 发版前确认

发版前必须确认工作区干净；存在未提交内容时先提示提交，不得继续发布流程。

打 tag、推送版本提交或创建 Release 前，必须先输出发布确认单并等待用户明确确认。确认单至少包含：

- 版本号和 `versionCode`
- 工作区状态和提交哈希
- 标签名和目标提交
- 安装包名称、大小和 SHA-256
- 更新内容
- 最低支持版本、是否强制更新
- 验证情况和未验证项
- 拟执行动作

## 推送与网络约束

- 推送分支、推送标签和创建 Release 只允许直连 GitHub 官方地址。
- 禁止使用 `gh-proxy` 等加速代理、镜像或中转服务执行推送、打标签或发布操作。
- 直连 GitHub 失败时必须立即停止并向用户报告，不得改用 GitHub API 重建提交、强制更新分支或标签、删除重建标签等替代方式。
- 禁止未经用户明确确认修改远端提交历史、分支引用或已发布标签。

## 发布流程

1. 确认工作区干净，检查当前标签后是否有未发版提交。
2. 递增 `versionCode` 和 `versionName` 并提交。
3. 本地执行 `.\gradlew.bat :app:assembleRelease`，确认正式签名构建成功。
4. 准备面向用户的更新内容，按附注标签注释格式写入。
5. 输出发布确认单并等待用户确认。
6. 推送 `master` 和附注标签 `vX.Y.Z`，由工作流自动构建发布。
7. 验证 `releases/latest/download/update.json` 返回新版本，APK 大小和 SHA-256 与确认单一致。
8. 工作流失败时查看 Actions 日志处理，不得使用代理或 GitHub API 绕过流程。

## update.json 字段

```json
{
  "versionCode": 1,
  "versionName": "1.0.0",
  "minSupportedVersionCode": 1,
  "force": false,
  "apk": {
    "url": "https://github.com/<owner>/<repo>/releases/latest/download/fengshen-assistant.apk",
    "size": 12345678,
    "sha256": "<64 位小写十六进制>"
  },
  "changelog": [
    "变更说明一",
    "变更说明二"
  ],
  "publishedAt": "2026-01-01T00:00:00Z"
}
```

- `versionCode`、`versionName` 必须与 `app/build.gradle.kts`、正式 APK 和标签一致。
- `apk.size` 等于正式 APK 字节数，`apk.sha256` 为 64 位小写十六进制。
- `apk.url` 使用固定资产名 `fengshen-assistant.apk` 的 `https://` 下载地址。
- `minSupportedVersionCode`：当前安装版本 `versionCode` 低于该值时强制更新；`0` 表示不限制，工作流默认值为 `1`，需要强制旧版本升级时在 `.github/workflows/release.yml` 中调高。
- `force`：为 `true` 时强制更新；与最低支持版本判断任一满足即强制更新，弹窗不可取消且不显示“稍后”。
- `changelog` 只写面向普通用户的程序功能与行为变更。

## 禁止事项

- 工作区不干净时不得构建发布包或进入发布确认。
- 未经用户确认，不得打 tag、推送或创建 Release。
- 不得复用已发布的 `versionCode` 或 `versionName`。
- 不得移动、覆盖已发布标签或替换已发布 Release 资产。
- 不得把调试签名包作为 Release 资产发布。
- 不得把签名文件、签名密码或 GitHub Secrets 提交到仓库。
