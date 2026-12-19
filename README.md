<div align="center">
  <h1>柠檬影视</h1>
  <p>Android 电视 / 手机 · 对接苹果 CMS（MacCMS）资源站 · 远程清单一键多站融合</p>
  <p>
    <b>TV</b> <code>com.lemon.yingshi.tv</code> ·
    <b>手机</b> <code>com.lemon.yingshi.mobile</code> ·
    当前版本 <b>1.0.42</b>
  </p>
  <p>
    <a href="https://github.com/jia070310/lemonTV-Film/releases">下载 Releases</a> ·
    <a href="docs/maccms-catalog.example.json">清单示例 JSON</a> ·
    <a href="docs/maccms-catalog.json">合集清单</a>
  </p>
</div>

> **本产品仅为播放与内容管理工具，不内置、不提供、不托管、不售卖任何影视资源，也不提供资源配置地址、账号或会员权益。内容及配置需由用户自行合法获取。**

## 这是什么

柠檬影视是面向 Android 电视盒与手机的本地播放客户端：界面在设备上运行，片源来自你自己订阅的 **MacCMS（苹果 CMS）** 站点清单。  
支持多站点同时启用、详情页多线路合并、超时自动跳过不可用站、全局敏感词过滤，以及设置内检查更新。

| 端 | 包名 | 安装包 |
| --- | --- | --- |
| 电视 / 盒子 | `com.lemon.yingshi.tv` | `LomenTV-release-vX.Y.Z.apk` / `*-android-tv.apk` |
| 手机 | `com.lemon.yingshi.mobile` | `LomenMobile-release-vX.Y.Z.apk` / `*-android-mobile.apk` |

手机与 TV 可同时安装；同端覆盖安装会保留本机设置与观看记录（同签名前提下）。

## 主要能力

- **远程资源清单**：只填一个 JSON/TXT 清单 URL，自动同步其中全部 MacCMS 站点  
- **多站融合**：片库 / 首页合并多站内容；详情页合并多站播放线路  
- **健康探测**：刷新时显示进度；不可用站点标记后跳过，不再反复探测  
- **敏感词过滤**：全局关键词对所有资源站生效（首页设置）  
- **扫码推送**：电视端展示固定端口二维码，手机填清单地址即可推送  
- **本机数据**：收藏、历史、偏好保存在本机

## 快速开始

1. 从 [Releases](https://github.com/jia070310/lemonTV-Film/releases) 下载对应 APK 并安装  
2. 打开应用 → **设置 → 资源管理 → 订阅资源清单**，填入清单文件的 HTTP(S) 地址 → 保存并同步  
3. 同步成功后即可浏览、搜索、播放；之后改服务器上的清单文件即可，应用约每 3 小时自动检查，也可点「立即刷新清单」

电视端也可扫码，在手机页填写清单地址后推送。

---

## 资源清单 JSON 教程

应用**不再逐条添加**站点，改为订阅一份挂在服务器上的清单文件。

示例：[`docs/maccms-catalog.example.json`](docs/maccms-catalog.example.json)  
合集（可直接订阅 raw 地址）：[`docs/maccms-catalog.json`](docs/maccms-catalog.json)

### 推荐格式（JSON）

UTF-8 编码，放到任意静态托管 / 网盘直链 / 自建服务器：

```json
{
  "name": "柠檬资源合集",
  "version": 1,
  "servers": [
    {
      "name": "天堂",
      "url": "https://api.example.com"
    },
    {
      "name": "西瓜资源",
      "url": "https://caiji.example.com"
    }
  ]
}
```

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `name` | 否 | 清单显示名，会出现在同步状态里 |
| `version` | 否 | 备注版本号，应用不强制校验 |
| `servers` | **是** | 站点数组；也可用 `sites` / `list` |
| `servers[].name` | 否 | 站点显示名（线路前缀会用到） |
| `servers[].url` | **是** | MacCMS **站点根地址**，如 `https://host` |

要点：

- `url` 填站点根即可，不必带 `/api.php/provide/vod/`（带了也会规范化去掉）  
- 字段别名：`base` / `api` ≈ `url`，`title` ≈ `name`  
- 纯数组也可以：`[ {"name":"A","url":"https://…"}, "https://only-url.com" ]`  
- 同步时**整表覆盖**本地 MacCMS 列表（以清单为准）  
- 内容未变（hash 相同）不会重复写盘；「立即刷新」可强制同步  

### 兼容格式（TXT）

一行一个站点，`#` 或 `//` 开头为注释：

```text
# 柠檬资源合集
天堂,https://api.example.com
西瓜资源|https://caiji.example.com
https://plain.example.com
```

- `名称,地址` 或 `名称|地址`  
- 也可以只有地址一行  

### 上传与订阅

1. 上传文件，确认浏览器能直接打开（返回 JSON/文本，不是登录页）  
2. 在应用里订阅完整 URL，例如：`https://your-cdn.example.com/maccms.json`  
3. 改文件后：等自动刷新，或设置里点「立即刷新清单」  

### 同步行为

| 时机 | 行为 |
| --- | --- |
| 首次保存清单地址 | 立即下载并启用全部站点 |
| 应用回到前台 | 距上次成功同步 ≥ 约 3 小时则自动检查 |
| 立即刷新清单 | 强制重新下载并应用；显示探测进度 |
| 清单变空 / 解析失败 | **保留**本地旧站点，并提示错误 |

### 注意

- 清单 URL 与站点 URL 都须为 `http://` 或 `https://`  
- 站点需为苹果 CMS（MacCMS）类 `provide/vod` 接口  
- 本产品不提供、不托管任何影视资源或清单地址；请自行合法获取  

---

## 构建

需 Python 3、JDK 17、Android SDK Build Tools。详见 [`docs/BUILD.md`](docs/BUILD.md)。

```powershell
cd lemon-MarcoTV
. .\scripts\setup_env.ps1
python -X utf8 scripts/build_android.py
```

版本号在 [`android/edition-versions.json`](android/edition-versions.json)。

## 赞赏支持

柠檬影视完全免费，赞赏全凭自愿，不影响任何功能。感谢你的支持。

| 微信赞赏码 |
| --- |
| <img src="docs/images/donate-wechat.png" width="260" alt="飛 的微信赞赏码"> |

## 声明

本仓库及发布包不包含影视片库、站点配置、订阅地址、账号或会员权益。使用者需自行合法获取配置与内容，并遵守相关服务条款。  
完整说明见 [`DISCLAIMER.md`](DISCLAIMER.md)（若有）与隐私相关文档。

原创改动与本仓库文档按 GPL-3.0-only 发布（见 `LICENSE`、`NOTICE`）；第三方组件适用各自许可。
