# lemon-MarcoTV

独立工程：基于 **Marco Movie Android TV** 原生 UI，对接柠檬影视 **MacCMS** 数据接口。

| 项 | 值 |
|---|---|
| 目录名 | `lemon-MarcoTV` |
| 包名 / applicationId | TV：`com.lemon.yingshi.tv`；手机：`com.lemon.yingshi.mobile`（可共存） |
| 应用名 | TV「柠檬影视TV」· 手机「柠檬影视」 |
| UI | Marco TV 原生 View（不搬 LomenTV0 Compose） |
| 许可 | GPL-3.0-only（见 `LICENSE`、`NOTICE`、`NOTICE.DERIVATIVE`） |

与 `LomenTV0`（Compose 版）并存；同包名安装会互相覆盖，调试时注意卸载其一。

## 构建（上游方式）

需 Python 3、JDK 17、Android SDK Build Tools。详见 `docs/BUILD.md`。

```powershell
cd D:\xiangmu\lemon影视TV\lemon-MarcoTV
$env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-17.0.21.102-hotspot'
# $env:MARCOMOVIE_BUILD_TOOLS = 'C:\Android\Sdk\build-tools\35.0.0'
python -X utf8 scripts/build_android.py
```

## 当前状态

- [x] 从 android-tv-v0.6.2 源码包落地本目录（当前构建 0.6.8）
- [x] 包名改为 `com.lemon.yingshi.tv`，应用标签改为「柠檬影视TV」
- [x] 顶栏删除：直播 / 网盘 / 投屏（我的页对应入口一并删除）
- [x] 删除「多端同步」入口（欢迎页 / 我的 / 设置 / 历史收藏 / 手机端）
- [x] 删除「蜘蛛网关」入口（我的 / 设置 / 手机端），服务默认停用
- [x] 删除「隐私空间」入口（我的 / 手机设置），功能默认停用
- [x] MacCMS 对接：复用 Marco type-1 CMS 首页/详情/播放（`api.php/provide/vod`）
- [x] **远程资源清单订阅**：只填清单文件 URL，自动/手动同步其中的多站点并多线路融合
- [x] 投屏默认关闭（不再自动启动）
- [x] 已打出 TV APK（开发签名）
- [x] 品牌图标已更换为柠檬胶片样式

## 安装包

- TV：`dist/LomenTV-*-android-tv.apk`（包名 `com.lemon.yingshi.tv`）
- 手机：`dist/LomenTV-*-android-mobile.apk`（包名 `com.lemon.yingshi.mobile`）
- TV 同包名会覆盖 Compose 版 LomenTV0；手机与 TV 可同时安装
- 当前为本地开发签名，非正式商店证书

## 使用（订阅资源清单）

应用**不再逐条添加** MacCMS 站点，改为订阅一份挂在服务器上的清单文件：

1. 按下方格式写好清单（JSON 推荐），上传到可公网或局域网访问的 HTTP(S) 地址  
2. 打开应用 → **设置 → 资源管理 → 订阅资源清单**，填入该文件链接并「保存并同步」  
   - 电视也可扫码，在手机页填写清单地址后推送  
3. 同步成功后，清单内站点全部启用；详情页可合并多站播放线路  
4. 之后只需改服务器上的清单文件；应用约每 **3 小时**自动检查更新，也可点 **「立即刷新清单」**

---

## 资源清单格式教程

示例文件：[`docs/maccms-catalog.example.json`](docs/maccms-catalog.example.json)  
当前合集清单：[`docs/maccms-catalog.json`](docs/maccms-catalog.json)（可直接订阅 raw 地址）

### 推荐：JSON

把文件存成 `.json`（UTF-8），放到任意静态托管 / 网盘直链 / 自己的服务器上。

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
|---|---|---|
| `name` | 否 | 清单显示名，会出现在同步状态里 |
| `version` | 否 | 版本号，仅作备注，应用不强制校验 |
| `servers` | **是** | 站点数组；也可用 `sites` / `list` 作为同义字段名 |
| `servers[].name` | 否 | 站点显示名（线路前缀会用到） |
| `servers[].url` | **是** | MacCMS **站点根地址**，如 `https://host` 或 `http://IP:端口` |

说明：

- `url` 填站点根即可，不必带 `/api.php/provide/vod/`；若带了也会被规范化去掉后缀  
- 也可用字段别名：`base` / `api` 代替 `url`，`title` 代替 `name`  
- 纯数组也可以：`[ {"name":"A","url":"https://…"}, "https://only-url.com" ]`  
- 同步时会**整表覆盖**本地 MacCMS 列表（以清单为准）  
- 内容没变（hash 相同）时不会重复写盘；点「立即刷新」可强制同步  

### 兼容：TXT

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

1. 将文件上传到服务器，确认浏览器能直接打开（返回 JSON/文本，不是登录页）  
2. 在应用里订阅该完整 URL，例如：  
   `https://your-cdn.example.com/maccms.json`  
3. 改文件后：等自动刷新，或设置里点「立即刷新清单」  

### 同步行为

| 时机 | 行为 |
|---|---|
| 首次保存清单地址 | 立即下载并启用全部站点 |
| 应用回到前台 | 距上次成功同步 ≥ 约 3 小时则自动检查 |
| 立即刷新清单 | 强制重新下载并应用 |
| 清单变空 / 解析失败 | **保留**本地旧站点，并提示错误（不会误清空） |

### 注意

- 本产品仅为播放工具，不提供、不托管任何影视资源或清单地址；内容与配置请自行合法获取  
- 清单 URL 与站点 URL 都须为 `http://` 或 `https://`  
- 站点需为苹果 CMS（MacCMS）类 `provide/vod` 接口，才能正常进首页与详情  
