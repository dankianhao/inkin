# inkin · 墨入

> 一个安卓手写输入法：**在任意 App 里手写，写完直接进那个输入框。**

## 为什么做这个

我用平板做数学题，想让 AI 帮我看看推导哪儿错了。但流程很别扭：

截图 → 存相册 → 切回对话框 → 点附件 → 从相册里翻出刚才那张 → 上传。

一道题来回四五步，思路就断了。

所以做了一个输入法：**在对话框里直接写，点一下发送，图就进去了。**

## 为什么必须是输入法

因为安卓只允许**输入法**往别的 App 的输入框里写东西。

| 方式 | 能不能写进别人的输入框 |
|---|---|
| 普通 App | ❌ |
| 悬浮窗 | ❌ 只能看 |
| 无障碍服务 | ⚠️ 能模拟粘贴，但脆弱、要额外权限 |
| **输入法** | ✅ 系统把输入连接直接给你 |

所以它不是"顺手做成了输入法"，而是"只能做成输入法"。

![画板](docs/images/pad.png)

![设置](docs/images/settings.png)

## 功能

**手写**
- 笔迹使用移植自 [`perfect-freehand`](https://github.com/steveruizok/perfect-freehand) 的轮廓算法，和 Excalidraw 同源
- 真实压感、跟手（读历史采样点 + `requestUnbufferedDispatch`）
- 手掌误触：系统取消事件整笔回滚，识别 `FLAG_CANCELED`，并用触控笔悬停状态忽略手掌
- 双指缩放 / 平移，双击复位；笔是"物理笔"，放大写更细
- 四色、六档粗细、网格、整笔橡皮、撤销 / 重做

**发送**
- 豆包走 `commitContent`（唯一支持直传的），其他走 `Ctrl+V` 键盘事件
- 发送前体检：没有输入连接就不发、**不清空笔迹**
- 剪贴板写入失败时不继续假装发送
- 失败不谎报

**其他**
- 贴底 / 悬浮两种形态，悬浮可拖动、可缩放
- 笔迹使用原子文件持久化，并在输入视图移除时强制落盘
- 存档：发完自动存进 Obsidian vault，一天一篇 markdown（SAF，不需要存储权限）
- 键盘切换：工具栏按钮 + 通知栏磁贴 + 桌面快捷方式
- 密码类输入框禁用手写；配置了打字键盘时尝试自动切换过去

## 安装

去 [Releases](https://github.com/dankianhao/inkin/releases) 下载 `inkin.apk`（发布密钥签名）。

1. 安装后：设置 → 系统 → 语言与输入法 → 启用「墨入」
2. 点任意输入框即可调出

**可选**：授予切换输入法的权限，让「键盘」按钮和磁贴能一步切换，不用弹系统选择器。

```bash
adb shell pm grant io.github.dankianhao.inkin android.permission.WRITE_SECURE_SETTINGS
```

**每次重装 APK 都要重新执行这条命令。**

## 构建

不需要 Gradle，直接用 `aapt2 + javac + d8 + apksigner`。

需要 **JDK 17** 和 Android SDK（`platform-34`、`build-tools 34.0.0`）。

```powershell
pwsh -File .\build.ps1 -Sdk "D:\AndroidToolchain\sdk" -Jdk "D:\AndroidToolchain\jdk"
```

在 `app/` 下运行，产物是 `app/build/inkin.apk`。存在 `app/.signing` 时使用发布密钥，
否则自动生成 debug 密钥。

## 已知限制

- 悬浮形态下点面板外的区域时，目标 App 会清掉焦点，导致面板收起——这是为了让 App 能正常滚动而做的取舍
- 图标在 28px 以下时，输入框那条线基本看不见
- 接了外接键盘时，系统默认不弹软键盘——需要在系统设置里打开「有实体键盘时也显示输入法」

## 设计文档

[`docs/设计定稿.md`](docs/设计定稿.md)

三十多节，记录了每一个决定和每一次翻车：为什么悬浮窗走了三次弯路、各家 App 粘贴策略的实测数据、笔迹压感怎么调、自适应图标的安全区是圆不是方。

比 README 长得多，但如果你想知道"为什么这么做"，答案都在里面。

## 开源

MIT。随便用、改、商用，不用问我。

这个点子的门槛不高，抄走界面容易，抄走手感不容易——所以我把踩过的坑都写进文档了。

## License

[MIT](LICENSE)





