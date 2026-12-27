# 柳课

柳州职业技术大学的非官方 Android 课表应用。登录学校统一身份认证后，可以同步课表、考试安排和成绩。同步过的课程可以离线查看。

## 1.5.2 使用指南

| 功能 | 操作 |
| --- | --- |
| 切换周次 | 点课表右上角的「选周」直接跳转，或左右滑动课表。松手前往回拖可取消翻页。 |
| 查看本周 | 点「回到本周」。下一节课提醒可以收起，点周次旁的提示可重新展开。 |
| 设置学期 | 在「我的 → 学期与周次」校准首周周一和学期长度。自动模式默认 20 周，遇到更晚的课程或考试会延长。 |
| 查看调课 | 在「调课」查看相邻两次同步之间的变化。点相关教务通知可在应用内阅读校内原文，下载附件暂不支持预览。 |
| 查看成绩 | 进入「考试 → 已考 → 成绩」查看成绩明细、加权平均分、绩点和分数分布。 |
| 调整外观 | 在「我的 → 外观」切换课表样式、深色模式和换页动画。简约课表保留每节上课时间和 12:15、17:40、21:40 三个放学时间。 |

2026 年秋季学期的第 1 周从 8 月 31 日开始，12 月 21 日至 27 日为第 17 周。应用与桌面组件共用学期设置。

## 应用内更新

「我的 → 更新与关于 → GitHub 检查更新」会依次请求：

1. GitHub Releases API：`https://api.github.com/repos/qinningya/liuke/releases/latest`
2. 静态版本文件 `version.json`（raw.githubusercontent.com 主源、jsDelivr 备源）

发现新版本后弹窗提供「取消 / 更新下载」，点击后在应用内下载并实时显示进度，完成后自动调起系统安装器覆盖安装，保留本机缓存与登录状态。

`version.json` 字段说明：

| 字段 | 说明 |
| --- | --- |
| `version` | 最新版本号，例如 `1.5.3` |
| `url` | Releases 页面地址 |
| `apk` | APK 直链（优先下载） |
| `apkRaw` | APK 备用直链（主源失败时自动切换） |

当前版本安装包放在 `dist/liuke-1.5.3.apk`。发布新版本时：更新 `versionCode` / `versionName` 并构建 APK → 将 APK 放入 `dist/` → 更新 `version.json` 的 `version` 与 `apk` / `apkRaw` 链接 → 推送到 `main`。

## 本地构建

需要 JDK 17、Android SDK 34 和 Build Tools 34.0.0。配置 `ANDROID_HOME` 或在本地 `local.properties` 中指定 `sdk.dir`。项目自带 Gradle 8.7 Wrapper。

在 Windows PowerShell 中运行

```powershell
.\gradlew.bat :app:assembleDebug
```

在 macOS 或 Linux 中运行 `sh ./gradlew :app:assembleDebug`。生成的 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`，最低支持 Android 7.0。

覆盖更新需要沿用原安装包的包名和签名证书。项目不包含签名私钥。请勿为了处理签名冲突直接卸载旧版，卸载会清除本地数据。

## 离线验证

先完成调试构建，再从项目根目录运行以下 PowerShell 命令。检查覆盖学期边界、跨年周次、考试日期、学号格式和通知链接，无需登录教务系统。

```powershell
$classes = 'app/build/intermediates/javac/debug/compileDebugJavaWithJavac/classes'
$cp = "$classes;$env:ANDROID_HOME/platforms/android-34/android.jar"
javac -encoding UTF-8 -cp $cp -d build/qa qa/RegressionCheck.java
java -cp "build/qa;$cp" com.lzpu.liuke.RegressionCheck
```

## 数据与登录

- 学号显示在「我的」姓名下方。应用使用 Android Keystore 加密保存学号和教务会话，退出登录时清除本机的会话和个人资料。
- 课表、调课记录、成绩和考试使用本地 SQLite 缓存。可在「我的 → 数据与隐私」中清理。
- 部分教务接口使用 HTTP。请在可信网络中使用，提交问题时请遮挡学号、姓名和会话信息。

## 许可

[MIT](LICENSE)
