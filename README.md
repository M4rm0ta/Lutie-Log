# 撸铁日志 LutieLog

一款**纯本地、不联网、无广告**的安卓力量训练记录 App。用数据量化每一次训练，让进步看得见。

- 平台：Android（minSdk 26 / targetSdk 37）
- 当前源码版本为 v2.13。徒手深蹲、俯卧撑和引体向上支持本地视觉计次和逐次动作评分，已保存训练组可在历史详情回看。[评分规则与实验边界](docs/动作评分设计.md)
- 语言：Kotlin + Jetpack Compose
- 数据全部保存在本机，无需注册登录，不收集任何个人信息

---

## 应用简介

「撸铁日志」面向有固定力量训练习惯的健身者，解决一个核心问题：**把每一次训练的重量、次数、组间休息、动作编排系统地记录下来，并据此分析训练量与进步趋势。**

相比商业健身 App，它没有订阅、没有广告、没有信息流推送，也不要求联网授权；打开即练、练完即存，界面采用克制的 iOS 风格设计。

## 目标人群

- 有规律力量训练（健身房「撸铁」）习惯、希望量化训练的健身爱好者
- 关注 1RM、总训练量、肌肉分布、体重变化等指标的进阶训练者
- 反感商业 App 广告与订阅、偏好本地隐私优先工具的用户
- 目前为个人开发者自用项目，界面与文案面向中文用户

---

## 七款外观主题

首页右上角打开「主题」，可选纯黑、银色、勃艮第红、冰川蓝、星宇橙、深蓝和经典蓝。主题覆盖首页、训练、历史、统计、身体五个页面，切换时保留正在进行的训练。星宇橙采用紧凑的圆角训练按钮。可单独选择是否跟随系统深浅色。

![五款机身配色在同一组示例训练数据上的真机对比（v2.9）](docs/screenshots/08_themes.png)

[主题接口与接入方式](docs/多主题接口.md) · [动作评分与实验边界](docs/动作评分设计.md) · [手机回放与电脑端双模型实验](docs/深蹲视觉实验.md)

## v2.7 界面截图

<table>
  <tr>
    <td align="center"><b>首页</b></td>
    <td align="center"><b>肌肉图选动作</b></td>
    <td align="center"><b>训练录入</b></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/01_home.png" width="220" /></td>
    <td><img src="docs/screenshots/02_muscle_picker.png" width="220" /></td>
    <td><img src="docs/screenshots/03_train_record.png" width="220" /></td>
  </tr>
</table>

<table>
  <tr>
    <td align="center"><b>训练历史</b></td>
    <td align="center"><b>数据统计</b></td>
    <td align="center"><b>身体数据</b></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/04_history.png" width="220" /></td>
    <td><img src="docs/screenshots/05_stats.png" width="220" /></td>
    <td><img src="docs/screenshots/06_body.png" width="220" /></td>
  </tr>
</table>

---

## 核心功能

**首页与训练续接**
- 首页直接选动作，提供上次训练摘要和最近动作快捷入口。未结束的训练可继续，已记录组由 Room 保存。

**动作选择**
- 内置 **193 个动作**，覆盖胸、背、腿、肩、手臂、核心、有氧七大分类
- 三种选动作方式并存：肌肉图点选（正面 / 背面人形）、列表分组、关键词搜索
- 肌肉图下钻：点击人体对应肌群，直接筛选该部位的全部动作

**训练记录**

- 首页可从「自由训练」切到 A 推、B 拉、C 腿轮换。每次保存有记录的计划训练后推进一天。训练中可换用预设备用动作，沿用剩余组数、次数和休息时间。
- 视觉计次支持逐次中文语音。开始前可勾选「保留骨架关键帧」，之后在核对页或历史详情轻触分项可查看起始、极值和回位姿态。只保留关节坐标。

- 三项自重动作可用相机或本地视频计次，实时拍摄支持缩放与切换前后摄。核对后回填当前组。[拍摄与实验说明](docs/深蹲视觉实验.md)
- 组间歇期间，应用运行一项限时前台服务，到点发送双段震动。Android 12 及以上可在倒计时卡片开启精确提醒。OPPO 的智能耗电管理可能冻结退到后台的计时器，卡片的「锁屏震动设置」提供本机「应用详情 → 耗电管理 → 完全允许后台行为」路径。暂停、跳过或到点即停止服务，调整时长会替换旧提醒。[Android 定时提醒说明](https://developer.android.com/develop/background-work/services/alarms)
- OPPO PHZ110 实测中，从训练页记录一组后退回桌面，以及记录一组后熄屏，两次休息均设为 90 秒。放行后台后，系统振动器分别在到点后约 46 毫秒和 50 毫秒开始双段震动，每次休息只触发一次。
- 输入区显示上组参考，「沿用上组」只回填数据，点底部「完成本组」后保存。超级组收在「更多」。
- 组左滑删除（带撤销）、右滑快速复制上一组
- 按动作单独记忆休息时间，内置休息计时器
- 支持特殊组类型：热身组、递减组、超级组（两个动作交替录入）
- 总训练量按「重量 × 次数」汇总并自动排除热身组；有氧独立记录，不污染力量统计

**数据分析**
- 统计页：常练动作两场对比、1RM 估算、训练日热力图和各部位距上次训练的时间。
- 身体页：按当地日期计算体重日均值，按真实日期间隔绘图，可展开逐条测量。
- 历史页：训练按天分组，可展开查看动作明细，支持会话级删除
- 内置全局崩溃日志收集，异常信息落地本机便于排查

---

## 技术栈

- **Kotlin 2.2** + **Jetpack Compose**（BOM 2026.02，Material 3）
- **Room 2.7** 本地数据库，含完整版本迁移（当前数据库版本 9）
- **Navigation Compose** 页面导航，**MVVM** 架构
- **Kotlin Coroutines** 异步处理，**Vico** 图表库
- KSP 注解处理

---

## 构建与运行

推荐使用 Android Studio 打开项目，Gradle 会自动同步并生成本机配置。

命令行构建 Debug 包：

```bash
# Windows
gradlew.bat assembleDebug

# macOS / Linux
./gradlew assembleDebug
```

构建产物路径：

```
app/build/outputs/apk/debug/app-debug.apk
```

> 说明：构建需要 `local.properties` 中的 `sdk.dir` 指向本机 Android SDK，用 Android Studio 打开时会自动生成，该文件不会被提交到仓库。

---

## 未来规划

当前版本为纯单机，以下为规划方向，**尚未开发**：

- **训练社区**：训练打卡动态、好友关注、点赞与评论；实时私聊（IM）将根据使用规模、服务器成本与合规要求再评估是否上线
- **苹果端（iOS）**：在安卓版本功能稳定后，评估跨平台或原生移植
- 历史会话的编辑能力、更多自定义动作管理等体验优化

---

## 数据来源与致谢

- 肌肉解剖矢量图基于 [flutter-body-atlas](https://github.com/kit-g/flutter-body-atlas)（BSD-3-Clause）改编，原始人体作品由 Ryan Graves 创作，依据 CC BY 4.0 许可使用
- 动作库在整理过程中参考了 Everkinetic（CC BY-SA 4.0）、free-exercise-db（Unlicense）等开源健身数据集
- 感谢以上开源项目与作者

---

## 开源协议

项目自有代码暂未单独指定开源协议。第三方资源保留各自许可。随附的 YOLO26n-Pose 权重及模型导出信息见 [NOTICE](app/src/main/assets/pose/NOTICE.txt) 和 [AGPL-3.0](app/src/main/assets/pose/LICENSE-AGPL-3.0.txt)。
