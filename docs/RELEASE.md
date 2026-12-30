# 版本发布规范

本规范约束主仓库 `fengshen-assistant` 的版本发布，源码、版本号和 GitHub Release 资产统一在主仓库维护。

## 版本号规则

- 版本号唯一来源为 `app/build.gradle.kts` 中的 `versionCode` 和 `versionName`。
- 每次发布 `versionCode` 必须递增 1，`versionName` 使用 `X.Y.Z` 形式。
- 主仓库使用附注标签 `vX.Y.Z`，标签名必须与 `versionName` 完全一致。
- 标签必须指向该版本的提交；已推送的标签不得移动、删除或覆盖。
- 标签之后如果还有未发版的代码提交，下次发布必须先递增版本号，不得继续复用旧版本号。

## 仓库职责

- 主仓库 `fengshen-assistant`：保存源码、版本号、标签和 GitHub Release 资产。
- GitHub Release 资产固定为 `fengshen-assistant.apk` 和 `update.json`，文件名不随版本变化。
- `update.json` 通过 Release 资产提供，应用从 `releases/latest/download/update.json` 读取更新清单。

## 发版前确认（强制）

发版前必须确认工作区干净；如果存在未提交的代码、文档或版本变更，必须先提示用户提交，工作区不干净不得构建发布包或进入发布确认。

打 tag、推送版本提交或创建 Release 之前，必须先向用户输出发布确认单，并等待用户明确确认后才能继续。未确认不得执行任何发布动作。

发布确认单必须包含以下信息：

```text
发布确认单
- 版本：vX.Y.Z（versionCode N）
- 工作区状态：主仓库干净，位于提交 <commit>
- 主仓库：拟打标签 vX.Y.Z，指向提交 <commit>
- 安装包：fengshen-assistant.apk
- 安装包大小：<bytes 字节>
- SHA-256：<64 位小写十六进制>
- 更新内容：<仅列程序功能与行为变更>
- 最低支持版本：<versionCode 或说明>
- 是否强制更新：是/否
- 验证情况：<已完成的实车/模拟器/mock 验证，未验证项必须注明>
- 影响范围：<涉及功能或风险>
- 拟执行动作：主仓库推送 master 与 vX.Y.Z 标签，工作流自动创建 GitHub Release 并上传资产

请确认是否执行以上发布动作。
```

用户确认后才可执行打 tag、推送和创建 Release。用户提出修改时，更新确认单后重新确认。

## 更新内容要求

- 更新内容面向普通用户，只描述用户可感知的功能或行为变化。
- 禁止出现专业术语、内部实现名词、类名、方法名、接口名、协议名、配置项或调试细节，例如 `Insets`、`DataStore`、`Activity`、`API`、`JSON`、`SHA-256`、`root`、`ADB`、硬编码、提交哈希等。
- 版本号、SHA-256 等技术校验信息只保留在发布确认单内部，不写入 `update.json` 的 `changelog` 和 GitHub Release 说明。

## 推送与网络约束

- 推送分支、推送标签和创建 Release 只允许直连 GitHub 官方地址。
- 禁止使用 `gh-proxy` 等加速代理、镜像或中转服务执行 `git push`、打标签或发布操作。
- 直连 GitHub 失败时必须立即停止并向用户报告，不得改用 GitHub API 重建提交、强制更新分支或标签、删除重建标签等替代方式。
- 禁止未经用户明确确认修改远端提交历史、分支引用或已发布标签。

## 发布流程

1. 确认主仓库工作区干净；存在未提交内容时先提示用户提交，不得继续发布流程。
2. 检查当前标签后是否存在未发版提交。
3. 递增 `versionCode` 和 `versionName`，提交版本变更，确保版本提交后工作区干净。
4. 执行 `.\gradlew.bat :app:assembleRelease`，确认正式签名构建成功。
5. 准备更新内容，按附注标签注释格式写入以 `- ` 开头的更新条目；更新内容必须符合上文要求。
6. 按上文输出发布确认单，等待用户明确确认。
7. 在主仓库推送 `master` 和附注标签 `vX.Y.Z`，标签推送后由 GitHub Actions 自动构建并发布。
8. 工作流自动校验版本和签名，生成 `update.json`，创建 GitHub Release 并上传 `fengshen-assistant.apk` 和 `update.json`。
9. 发布后验证 `releases/latest/download/update.json` 返回新版本，APK 大小和 SHA-256 与确认单一致。
10. 工作流失败时查看 Actions 日志处理，不得使用代理或 GitHub API 绕过流程，不得覆盖已存在的标签或 Release。

## 自动构建与发布

- 工作流文件：`.github/workflows/release.yml`。
- 推送 `vX.Y.Z` 标签自动执行完整构建与发布流程。
- `workflow_dispatch` 手动触发只执行构建、版本和签名校验并上传构建产物，不创建 Release。
- 正式签名文件和 `keystore.properties` 不得提交到仓库；工作流通过 GitHub Secrets 临时还原签名文件，构建结束后清理。
- 主仓库需配置 4 个签名 Secret：
  - `RELEASE_KEYSTORE_BASE64`
  - `RELEASE_STORE_PASSWORD`
  - `RELEASE_KEY_ALIAS`
  - `RELEASE_KEY_PASSWORD`
- 附注标签注释示例：

```text
git tag -a v1.0.0 -m "v1.0.0" -m "- 修复某功能问题
- 优化某操作体验"
```

- 工作流只读取标签注释中以 `- ` 开头的行作为 `update.json` 的 `changelog` 和 GitHub Release 说明，更新内容必须符合上文要求。
- 主仓库已存在同名 Release 时工作流直接失败，不覆盖已发布版本。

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

- `versionCode`、`versionName` 必须与 `app/build.gradle.kts`、正式 APK 和主仓库标签一致。
- `apk.size` 必须等于正式 APK 字节数，`apk.sha256` 必须为 64 位小写十六进制。
- `apk.url` 使用固定资产名 `fengshen-assistant.apk` 的 Release 下载地址，必须为 `https://`。
- `changelog` 只写程序功能与行为变更，面向普通用户描述可感知变化，禁止出现专业术语、内部实现名词和调试细节；文档、规范、README、发布流程等非程序变更不得写入更新内容或发布清单。

## 一致性校验

发布完成后确认以下内容一致：

- 主仓库标签 `vX.Y.Z` 指向的提交中 `versionCode`、`versionName`。
- GitHub Release `vX.Y.Z` 中 `update.json` 的版本、大小、SHA-256。
- Release 资产 `fengshen-assistant.apk` 的实际大小、SHA-256 和包内版本。

## 禁止事项

- 工作区不干净（存在未提交的代码、文档或版本变更）时，不得构建发布包或进入发布确认，必须先提示用户提交。
- 未经用户确认输出发布确认单，不得打 tag、推送或创建 Release。
- 不得复用已发布的 `versionCode` 或 `versionName`。
- 不得移动、覆盖已发布标签或替换已发布 Release 资产。
- 不得在版本号未递增时把标签后的新提交打包发布。
- 不得把调试签名包作为 Release 资产发布。
- 不得把签名文件、签名密码或 GitHub Secrets 提交到仓库。
- 不得使用加速代理推送，不得在直连失败后改用 GitHub API 或其他方式重建提交、修改远端历史。
