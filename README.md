# 每日科技与影视早晚报（Daily Briefing Monorepo）

个人定制的「每日科技与影视早晚报」云端自动化生成与发布系统 + Android 原生客户端与 Jetpack Glance 桌面小组件。

## 目录结构

- `backend/`：Python 3.11 云端定时生成流水线（`google-genai` + Google Search Grounding + `httpx`/`BeautifulSoup` 实抓 + 7 天去重 + 2.2 移动端精排 HTML 渲染）。
- `data/dedup_ledger.json`：过去 7 天已报道核心主题去重账本（自动追加并清理过期条目）。
- `public/`：GitHub Pages 静态发布目录（`latest.json`、`latest.html`、`index.html`、`index.json`、`archive/*.html`）。
- `android/`：Kotlin + Jetpack Compose + Jetpack Glance（4x2 / 4x3 桌面小组件）+ WorkManager（每 2 小时静默同步）+ DataStore（断网缓存）+ WebView（外部链接自动跳转 Chrome Custom Tabs / 系统浏览器）。
- `.github/workflows/daily-briefing.yml`：每天北京时间 08:30（UTC `30 0 * * *`）早报、18:30（UTC `30 10 * * *`）晚报自动生成并部署至 GitHub Pages。
- `.github/workflows/build-apk.yml`：推送 `android/**` 时自动编译并上传可安装 APK 到 GitHub Actions Artifacts。

## 快速部署清单

1. **配置 GitHub Secrets**（Repository → Settings → Secrets and variables → Actions → **Secrets**）：
   - `GEMINI_API_KEY`（必填）：Google AI Studio 申请的 Gemini API Key。
   - `TMDB_API_KEY`（可选，个人非商用免费）：用于为影视板块自动拉取官方高清电影剧照与竖版海报（不填则自动回退至信源 `og:image` + 内联 SVG 图表）。
2. **可选配置 Variables**（同一页面 → **Variables**）：
   - `GEMINI_MODEL`：默认 `gemini-3.5-flash-lite`（可按需改为 `gemini-3.8-flash`、`gemini-2.5-flash-lite` 等）。
   - `ENABLE_GOOGLE_SEARCH`：默认 `true`（开启 Google Search Grounding；若使用未绑卡的纯免费层 Key 且模型不支持 API 侧 Search Grounding，可设为 `false` 降级运行）。
   - `ENABLE_MEDIA_ENRICHMENT`：默认 `true`（开启真实信源 `og:image` / HF 论文图 / TMDB 海报提取与 WebP 压缩内联；**严禁且不含任何 AI 生图**）。
3. **开启 GitHub Pages**（Repository → Settings → Pages）：
   - Build and deployment → Source 选择 **GitHub Actions**。
4. **验证与获取 APK**：
   - 在 **Actions** → **Daily Briefing Pipeline & GitHub Pages** 手动点击 **Run workflow** 选择 `morning` 或 `evening` 触发首次发布。
   - 在 **Actions** → **Build Android APK** 下载 `DailyBriefing-APK`（`DailyBriefing-debug.apk`）直接安装到手机。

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
