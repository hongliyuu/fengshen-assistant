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

打 tag、推送版本提交或创建 Release 之前，必须先向用户输出发布确认单，并等待用户明确确认后才能继续。未确认不得执行任何发布动作。

发布确认单必须包含以下信息：

```text
发布确认单
- 版本：vX.Y.Z（versionCode N）
- 主仓库：拟打标签 vX.Y.Z，指向提交 <commit>
- 发布仓库：update.json 更新为 versionCode=N、versionName=X.Y.Z
- 安装包：fengshen-assistant.apk
- 安装包大小：<bytes 字节>
- SHA-256：<64 位小写十六进制>
- 更新内容：<逐条列出>
- 最低支持版本：<versionCode 或说明>
- 是否强制更新：是/否
- 验证情况：<已完成的实车/模拟器/mock 验证，未验证项必须注明>
- 影响范围：<涉及功能或风险>
- 拟执行动作：主仓库提交并推送标签、发布仓库提交并推送标签、创建 GitHub Release 并上传资产

请确认是否执行以上发布动作。
```

用户确认后才可执行提交、打 tag、推送和创建 Release。用户提出修改时，更新确认单后重新确认。

## 发布流程

1. 确认工作区干净，检查当前标签后是否存在未发版提交。
2. 递增 `versionCode` 和 `versionName`，提交版本变更。
3. 执行 `.\gradlew.bat :app:assembleRelease`，确认正式签名构建成功。
4. 计算正式 APK 的大小和 SHA-256，准备更新日志与 `update.json`。
5. 按上文输出发布确认单，等待用户明确确认。
6. 在主仓库为版本提交创建并推送附注标签 `vX.Y.Z`，推送 `master` 和标签。
7. 在发布仓库更新 `update.json` 和必要的 `README.md`，提交并推送；创建并推送同名附注标签 `vX.Y.Z`。
8. 在发布仓库创建 GitHub Release `vX.Y.Z`，上传 `fengshen-assistant.apk` 和 `update.json`。
9. 发布后验证 `releases/latest/download/update.json` 返回新版本，APK 大小和 SHA-256 与确认单一致，并核对两个仓库标签指向正确。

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
- `changelog` 面向用户，只写实际变更结论。

## 一致性校验

发布完成后确认以下内容一致：

- 主仓库标签 `vX.Y.Z` 指向的提交中 `versionCode`、`versionName`。
- 发布仓库标签 `vX.Y.Z` 对应提交中的 `update.json`。
- GitHub Release `vX.Y.Z` 中 `update.json` 的版本、大小、SHA-256。
- Release 资产 `fengshen-assistant.apk` 的实际大小、SHA-256 和包内版本。
- 两个仓库的标签名称和版本号完全一致。

## 禁止事项

- 未经用户确认输出发布确认单，不得提交版本、打 tag、推送或创建 Release。
- 不得复用已发布的 `versionCode` 或 `versionName`。
- 不得移动、覆盖已发布标签或替换已发布 Release 资产。
- 不得在版本号未递增时把标签后的新提交打包发布。
- 不得把调试签名包作为 Release 资产发布。
