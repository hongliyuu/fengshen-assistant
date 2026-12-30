# 版本发布规范

本规范约束主仓库 `fengshen-assistant` 与发布仓库 `fengshen-assistant-releases` 的版本一致性。两个仓库使用相同的版本号和 tag 名称。

## 版本号规则

- 版本号唯一来源为 `app/build.gradle.kts` 中的 `versionCode` 和 `versionName`。
- 每次发布 `versionCode` 必须递增 1，`versionName` 使用 `X.Y.Z` 形式。
- 主仓库与发布仓库均使用附注标签 `vX.Y.Z`，标签名必须与 `versionName` 完全一致。
- 标签必须指向该版本的提交；已推送的标签不得移动、删除或覆盖。
- 标签之后如果还有未发版的代码提交，下次发布必须先递增版本号，不得继续复用旧版本号。

## 仓库职责

- 主仓库 `fengshen-assistant`：保存源码、版本号变更和源码标签。
- 发布仓库 `fengshen-assistant-releases`：保存 `update.json`、`README.md`、与主仓库同名的标签，以及 GitHub Release 资产。
- Release 资产固定为 `fengshen-assistant.apk` 和 `update.json`，文件名不随版本变化。

## 发版前确认（强制）

发版前必须确认工作区干净；如果存在未提交的代码、文档或版本变更，必须先提示用户提交，工作区不干净不得构建发布包或进入发布确认。

打 tag、推送版本提交或创建 Release 之前，必须先向用户输出发布确认单，并等待用户明确确认后才能继续。未确认不得执行任何发布动作。

发布确认单必须包含以下信息：

```text
发布确认单
- 版本：vX.Y.Z（versionCode N）
- 工作区状态：主仓库干净，位于提交 <commit>；发布仓库干净
- 主仓库：拟打标签 vX.Y.Z，指向提交 <commit>
- 发布仓库：update.json 更新为 versionCode=N、versionName=X.Y.Z
- 安装包：fengshen-assistant.apk
- 安装包大小：<bytes 字节>
- SHA-256：<64 位小写十六进制>
- 更新内容：<仅列程序功能与行为变更>
- 最低支持版本：<versionCode 或说明>
- 是否强制更新：是/否
- 验证情况：<已完成的实车/模拟器/mock 验证，未验证项必须注明>
- 影响范围：<涉及功能或风险>
- 拟执行动作：主仓库打标签并推送、发布仓库提交并推送标签、创建 GitHub Release 并上传资产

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

1. 确认主仓库和发布仓库工作区干净；存在未提交内容时先提示用户提交，不得继续发布流程。
2. 检查当前标签后是否存在未发版提交。
3. 递增 `versionCode` 和 `versionName`，提交版本变更，确保版本提交后工作区干净。
4. 执行 `.\gradlew.bat :app:assembleRelease`，确认正式签名构建成功。
5. 计算正式 APK 的大小和 SHA-256，准备仅包含程序变更的更新日志与 `update.json`。
6. 按上文输出发布确认单，等待用户明确确认。
7. 在主仓库为版本提交创建并推送附注标签 `vX.Y.Z`，推送 `master` 和标签。
8. 在发布仓库更新 `update.json` 和必要的 `README.md`，提交并推送；创建并推送同名附注标签 `vX.Y.Z`。
9. 在发布仓库创建 GitHub Release `vX.Y.Z`，上传 `fengshen-assistant.apk` 和 `update.json`。
10. 发布后验证 `releases/latest/download/update.json` 返回新版本，APK 大小和 SHA-256 与确认单一致，并核对两个仓库标签指向正确。

## update.json 字段

```json
{
  "versionCode": 6,
  "versionName": "1.1.4",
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
- 发布仓库标签 `vX.Y.Z` 对应提交中的 `update.json`。
- GitHub Release `vX.Y.Z` 中 `update.json` 的版本、大小、SHA-256。
- Release 资产 `fengshen-assistant.apk` 的实际大小、SHA-256 和包内版本。
- 两个仓库的标签名称和版本号完全一致。

## 禁止事项

- 工作区不干净（存在未提交的代码、文档或版本变更）时，不得构建发布包或进入发布确认，必须先提示用户提交。
- 未经用户确认输出发布确认单，不得打 tag、推送或创建 Release。
- 不得复用已发布的 `versionCode` 或 `versionName`。
- 不得移动、覆盖已发布标签或替换已发布 Release 资产。
- 不得在版本号未递增时把标签后的新提交打包发布。
- 不得把调试签名包作为 Release 资产发布。
- 不得使用加速代理推送，不得在直连失败后改用 GitHub API 或其他方式重建提交、修改远端历史。
