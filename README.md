# 每日科技与影视早晚报（Daily Briefing Monorepo）

个人定制的「每日科技与影视早晚报」云端自动化生成与发布系统 + Android 原生客户端与 Jetpack Glance 桌面小组件。

## 目录结构

- `backend/`：Python 3.11 云端定时生成流水线（多源实时抓取 + 腾讯行情/The Numbers/HF Daily Papers/豆瓣硬数据 + `gemini-3.8-flash` 双轮事实核查 + 7 天去重 + 2.2 移动端精排 HTML 渲染 + 6～8 分钟 AI 精讲播客口播与 48kHz 256k AAC `.m4a` 母带压缩）。
- `data/dedup_ledger.json`：过去 7 天已报道核心主题去重账本（自动追加并清理过期条目）。
- `public/`：GitHub Pages 静态发布目录（`latest.json`、`latest.html`、`index.html`、`index.json`、`podcast.xml`、`archive/*.html`；`public/audio/*.m4a` 通过 `podcast-audio` Release 滚存 14 期并部署至 Pages，不进入 Git 提交历史）。
- `android/`：Kotlin + Jetpack Compose + Media3 ExoPlayer/MediaSession（熄屏/后台/锁屏/蓝牙播客播放）+ Jetpack Glance（4x2 / 4x3 桌面小组件）+ WorkManager（每 2 小时静默同步）+ DataStore（断网缓存）+ WebView（外部链接自动跳转 Chrome Custom Tabs / 系统浏览器）。
- `.github/workflows/daily-briefing.yml`：每天北京时间 08:30（UTC `30 0 * * *`）早报、18:30（UTC `30 10 * * *`）晚报自动生成并部署至 GitHub Pages。
- `.github/workflows/build-apk.yml`：推送 `android/**` 时自动编译并上传可安装 APK 到 GitHub Actions Artifacts。

## 快速部署清单

1. **配置 GitHub Secrets**（Repository → Settings → Secrets and variables → Actions → **Secrets**）：
   - `GEMINI_API_KEY`：Google AI Studio 申请的 Gemini API Key。
2. **可选配置 Variables**（同一页面 → **Variables**）：
   - `GEMINI_MODEL`：默认 `gemini-3.8-flash`。
   - `ENABLE_GOOGLE_SEARCH`：默认 `false`（免绑卡免费层使用多源实时抓取替代 Search Grounding）。
   - `ENABLE_PODCAST`：默认 `true`（自动生成 6～8 分钟精讲播客音频与 `podcast.xml`）。
   - `PODCAST_VOICE`：默认音色 ID（由 Voice Design 定制，可按需替换）。
3. **开启 GitHub Pages**（Repository → Settings → Pages）：
   - Build and deployment → Source 选择 **GitHub Actions**。
4. **验证与获取 APK / 播客 RSS**：
   - 在 **Actions** → **Daily Briefing Pipeline & GitHub Pages** 手动点击 **Run workflow** 选择 `morning` 或 `evening` 触发发布。
   - 在 **Actions** → **Build Android APK** 下载 `DailyBriefing-APK`（`DailyBriefing-debug.apk`）安装到手机，或将 `https://<owner>.github.io/<repo>/podcast.xml` 添加到任意播客 App。

## 本地开发与测试

```bash
# 后端单测
python3 -m venv .venv && .venv/bin/pip install -r backend/requirements.txt
.venv/bin/pytest -v backend/tests

# 后端离线演练（不消耗 API Key）
.venv/bin/python -m backend.main --edition morning --mock

# Android 编译 Debug APK
cd android && ./gradlew :app:assembleDebug
```
