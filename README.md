# 南院课表（unn-timetable）

为**南宁学院**学生做的开源课表 App，类似超级课程表 / NewClass：嫌学校教务太难用，就自己写一个。

免费、开源、无广告。**非学校官方应用**，与南宁学院无隶属关系。

## 功能

- **今日课表**：下一节课提醒、今日时间线（带上课时间）、明日预告
- **周课表**：对照超级课程表——顶部周次/学期、日期行（今天高亮）、左侧节次+作息时间、课程跨节合并彩色块（课程名@教室）、左右滑切周、点标题选周、显示非本周课程、点空白格加课、点块看详情/编辑、长按删除
- **当前周自动算**：按开学日期推算周次和每一天日期，「生活」里可改学期名、开学日期，或一键校准当前周
- **空教室参考**：按已导入课表推算常用教室某节是否空闲（非学校实时数据）
- **手动加课**：同步不了也能自己加，课程可编辑
- **教务同步**：微信扫码或账号密码登录，自动导入整学期课表
- **取件码**：淘宝/拼多多官方网页入口（自己登录，支持二维码登录，App 不保存账号密码）、提取本页取件码、授权后读取手机短信自动提取取件码（新短信到达自动提取、粘贴提取保留）、常用取件点、菜鸟身份码条形码/二维码大图出示（号码只存本机）
- **应用内更新 + 桌面小组件 + ICS 导出**

## 下载安装（安卓）

1. 打开本仓库的 **Releases** 页面
2. 下载 `unn-timetable.apk`
3. 手机上点开安装（需要允许「安装未知应用」）
4. 之后有新版不用再来网页下载：App 启动会自动检查更新，也可在「我的」里点「检查更新」，应用内下载安装

自动打包配置在 `docs/build-apk.yml.txt`：在 GitHub 网页端新建文件 `.github/workflows/build-apk.yml`，把该文件内容粘贴进去提交，之后每次更新代码都会自动打包 APK 并更新到 Releases 的 `latest` 版本。（Muse 的 GitHub App 没有 workflows 权限，所以这一步需要仓库主人手动建一次。）

> iOS 暂不支持（没有苹果开发者账号）。代码是原生 Kotlin，只做了安卓版。

## 教务同步说明

- 学校教务是正方系统：`jw.unn.edu.cn`（一网通办 `ehall.unn.edu.cn` 跳转进入）
- App 在**本机直连**学校教务：先拿学校下发的 RSA 公钥加密密码，再登录调用课表接口
- **账号密码不经过任何第三方服务器**；密码用 Android Keystore 加密后只存在你手机本地
- 正方系统各校配置略有差异：如果学校开启验证码或改了接口，同步可能失败，App 会给出明确报错；手动加课不受影响
- 课表数据以学校教务系统为准

## 本地打包

需要 JDK 17 和 Android SDK（compileSdk 34）：

```bash
# 有 Gradle 8.7 的环境
gradle assembleDebug
# APK 在 app/build/outputs/apk/debug/app-debug.apk
```

也可以用 Android Studio 打开本项目直接运行。仓库没有提交 Gradle Wrapper 的 jar 文件，CI 里用 `gradle/actions/setup-gradle` 安装 Gradle 8.7 后打包。

## 技术栈

- 原生 Kotlin，纯程序化 UI，**零第三方依赖**
- 网络：`HttpURLConnection`；密码加密：RSA（教务公钥）+ Android Keystore AES-GCM（本地存储）
- 打包：GitHub Actions 自动构建并发布到 Releases

## 项目结构

```
app/src/main/java/cn/unn/timetable/
├── MainActivity.kt      # 三个页面：取件码 / 课表 / 生活
├── ZhengfangClient.kt   # 正方教务登录与课表同步
├── Store.kt             # 本地存储（密码 Keystore 加密）
└── Models.kt            # 课程数据模型、取件码短信提取
```

## 免责声明

本项目为学生个人开源作品，非南宁学院官方应用。教务账号请只在自己的手机上使用，不要把账号密码发给任何人。因使用本 App 造成的账号或数据问题，作者不承担责任；如学校要求下线，将配合处理。

## License

MIT

维护者发版注意：每次发版同时递增 `app/build.gradle.kts` 的 versionCode/versionName 和根目录 `version.json`，应用内更新靠它判断新版。
