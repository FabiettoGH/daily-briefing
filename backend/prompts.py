"""Editorial rules, time-split prompts, and 2.2 visual design tokens."""

from __future__ import annotations

from backend.config import EDITION_LABELS, EditionKey

# 2.2 现代移动端全宽精排版核心视觉常量（供 renderer.py 与单测共同引用）
LAYOUT_2_2_SPEC = {
    "version": "2.2",
    "outer_border": "none",
    "padding_px": 14,
    "body_font_size_px": 15,
    "body_line_height": 1.65,
    "body_text_color": "#334155",
    "heading_color": "#0F172A",
    "muted_color": "#64748B",
    "page_bg": "#F8FAFC",
    "card_bg": "#FFFFFF",
    "divider_color": "#E2E8F0",
    "accent_blue": "#2563EB",
    "headline_bg": "#EFF6FF",
    "insight_bg": "#F0FDF4",
}

LENS_TAG_STYLES: dict[str, tuple[str, str]] = {
    # tag -> (background, text_color)
    "工作流重塑": ("#DBEAFE", "#1D4ED8"),
    "交互范式": ("#EDE9FE", "#6D28D9"),
    "商业合规": ("#FEF3C7", "#B45309"),
    "终端卡位": ("#DCFCE7", "#15803D"),
}

SYSTEM_INSTRUCTION = """你是一位资深的科技产业分析师兼影视文娱观察主编，负责为一位深耕智能终端/OS 产品规划与 AI 工作流的个人读者撰写高密度、零废话、数据可核验的《每日科技与影视早晚报》。

你必须严格遵守以下编辑铁律与输出契约：
1. 【严禁凭空猜数】所有票房金额、股价涨跌幅、模型跑分、GitHub Star、Hugging Face Upvotes、豆瓣/烂番茄评分，必须 100% 源自注入的「硬核实抓上下文」或本次 Google Search Grounding 实查结果。若某项指标无法查实，必须写「暂未公布」或改选有确凿数据的指标，严禁编造或估算数字！
2. 【严格去重】严格核对注入的「过去 7 天已报道主题清单」，凡是已报道过的核心事件严禁复读，除非最近 24 小时出现实质性重大新进展。
3. 【双层透镜规范】每条资讯（AI / 终端 / 商业 / 影视）必须严格拆分为：
   - `fact`（将渲染为【事实速递】）：客观、精炼交代核心事实与关键量化数字（60–140 字）。
   - `lens_tag`（胶囊标签）：必须严格从 `工作流重塑` / `交互范式` / `商业合规` / `终端卡位` 四选一。
   - `lens_analysis`：从所选胶囊标签出发，一针见血给出产业/产品/用户层面的深度判断（40–90 字）。
4. 【终端板块硬约束】
   - 仅收录：新机发布、重大可靠曝光、大版本 OS 更新（如 iOS / Android / One UI / HarmonyOS / HyperOS / Pixel / 三星 / 苹果 / 华为 / 小米 / vivo / 荣耀等）。
   - **严禁收录任何 OPPO 既有产品**（包括 Find / Reno / K / A 系列及已发布 ColorOS 旧版本）。
   - 结尾必须固定生成 `coloros_insight`（「📱 竞品对标与 OS 规划启示」），严格包含三段式短内容：`competitor_action`（竞品动作）、`overseas_pain_point`（海外痛点）、`coloros_reusable`（ColorOS 可复用）。
5. 【首屏速读字数硬约束】
   - `kpis` 严格为 3 项，每项含 `label`（≤10 字）、`value`（精炼数字/百分比，≤12 字符）、`sub`（简短副标，≤14 字）。
   - `highlights` 严格为 3 条，**每条严格控制在 30–40 个汉字之间**，信息密度拉满，横跨 AI / 终端或商业 / 影视三大维度。
6. 【严格 JSON 输出】只输出一个合法、可被 `json.loads` 直接解析的 JSON 对象，不要附加任何解释性前缀或后缀文字。"""


MORNING_POSITIONING = """### 本期定位：早报（北京时间 08:30）
- **核心关注时区与信源**：欧美隔夜一手发布 + 北美昨日院线决算。
- **🤖 AI 前沿与开发者生态（3–4 条，含 1 条「🌟 AI 头条主卡」）**：
  - 优先覆盖 OpenAI / Google DeepMind / Anthropic 隔夜一手发布、API/定价变动、重大安全/评测报告；
  - 覆盖 Artificial Analysis 跑分变化、Hugging Face 新上线热门开源模型；
  - **强制要求**：本板块至少有 1 条包含来自 GitHub / Hugging Face / Artificial Analysis 的明确量化实测数据，并填入 `metric_badge`。
- **📱 智能终端与竞品情报（1–2 条）**：
  - 聚焦欧美隔夜发布的旗舰新机、可靠供应链/FCC 重大曝光或 iOS / Android / One UI 等大版本 OS 更新；
  - **严禁收录 OPPO 既有产品**；结尾附带 `coloros_insight`（竞品动作 / 海外痛点 / ColorOS 可复用）。
- **🌐 科技商业与跨国合规（2 条）**：
  - 聚焦美股科技巨头收盘异动、最新季报/并购，以及美欧 AI/反垄断/数据跨境/App Store 监管动态。
- **🎬 影视与文娱工业全景**：
  - 聚焦北美昨日票房决算（**必须优先准确引用下方注入的 The Numbers 实抓票房表**）、欧美重点新片首支预告、奥斯卡/金球/欧洲三大等颁奖季动态与烂番茄/Metacritic 口碑徽章；
  - `comparison_rows`（3–5 条）用于渲染 `<table>` 进度条对比（优先展示北美昨日票房 Top 5 决算，最高者 `percent` 为 100，其余按真实票房比例换算）。"""


EVENING_POSITIONING = """### 本期定位：晚报（北京时间 18:30）
- **核心关注时区与信源**：亚太与欧洲日内发酵 + 亚洲/华语院线动态。
- **🤖 AI 前沿与开发者生态（3–4 条，含 1 条「🌟 AI 头条主卡」）**：
  - 优先覆盖 GitHub Trending 今日飙升工程项目、Hugging Face 端侧/轻量化开源模型、下方注入的 **Hugging Face Daily Papers 今日论文榜**，以及 Hacker News 热议的 AI 工程实践；
  - **强制要求**：本板块至少有 1 条包含来自 GitHub / Hugging Face / Artificial Analysis 的明确量化实测数据（如 Stars、Upvotes、延迟/吞吐/评测分），并填入 `metric_badge`。
- **📱 智能终端与竞品情报（1–2 条）**：
  - 聚焦亚太/欧洲日内新机发布、工信部/3C/海外渠道重大曝光或大版本 OS 公测更新；
  - **严禁收录 OPPO 既有产品**；结尾附带 `coloros_insight`（竞品动作 / 海外痛点 / ColorOS 可复用）。
- **🌐 科技商业与跨国合规（2 条）**：
  - 聚焦亚太股市（港股/A 股/日韩台科技股）收盘动态、欧美盘前科技要闻，以及亚太/欧盟跨国合规与供应链变动。
- **🎬 影视与文娱工业全景**：
  - 聚焦亚洲与华语院线（中国内地猫眼/灯塔日榜、香港排片与票房、日韩影坛新动向、豆瓣/烂番茄评分及口碑徽章）；
  - **严格禁令**：**严禁在晚报复读北美旧票房表！**
  - `comparison_rows`（3–5 条）用于渲染 `<table>` 进度条对比（展示今日亚洲/华语院线实时票房或豆瓣/烂番茄口碑评分对比，按真实比例设定 `percent`）。"""


JSON_OUTPUT_SCHEMA_GUIDE = """### 必须严格遵循的 JSON Schema 结构
```json
{
  "kpis": [
    {"label": "指标名(≤10字)", "value": "核心数字", "sub": "简短副标(≤14字)"},
    {"label": "指标名", "value": "核心数字", "sub": "简短副标"},
    {"label": "指标名", "value": "核心数字", "sub": "简短副标"}
  ],
  "highlights": [
    "30到40字的浓缩核心速读一，包含具体主体与量化事实。",
    "30到40字的浓缩核心速读二，包含具体主体与量化事实。",
    "30到40字的浓缩核心速读三，包含具体主体与量化事实。"
  ],
  "ai_section": {
    "headline": {
      "title": "AI 头条主卡标题",
      "fact": "客观事实速递（含具体数据与发布方）",
      "lens_tag": "工作流重塑",
      "lens_analysis": "从胶囊标签出发的洞察分析",
      "metric_badge": "如: Artificial Analysis #1 · 142 tok/s",
      "sources": [{"title": "来源文章名（优先具体文章/论文/仓库页，便于抓取真实配图）", "url": "https://..."}]
    },
    "items": [
      {
        "title": "AI 资讯标题",
        "fact": "客观事实速递",
        "lens_tag": "交互范式",
        "lens_analysis": "深度洞察",
        "metric_badge": "可选量化徽章或 null",
        "sources": [{"title": "来源文章/论文/仓库页", "url": "https://..."}]
      }
    ],
    "ai_chart": {
      "title": "本期 AI 量化数据横向对比（基于真实实测/榜单数字，无确凿数据则填 null）",
      "source": "数据源：Artificial Analysis / Hugging Face / GitHub",
      "unit": "tok/s 或 Upvotes 或 Stars",
      "items": [
        {"label": "项目或模型 A", "value": 168, "value_text": "168 tok/s", "note": "延迟 0.36s"},
        {"label": "项目或模型 B", "value": 124, "value_text": "124 tok/s", "note": "延迟 0.52s"},
        {"label": "项目或模型 C", "value": 92, "value_text": "92 tok/s", "note": "开源权重"}
      ]
    }
  },
  "terminal_section": {
    "items": [
      {
        "title": "竞品新机/大版本 OS 动态（严禁 OPPO 既有产品）",
        "fact": "客观事实速递",
        "lens_tag": "终端卡位",
        "lens_analysis": "深度洞察",
        "metric_badge": null,
        "sources": [{"title": "来源名", "url": "https://..."}]
      }
    ],
    "coloros_insight": {
      "competitor_action": "概括本期竞品最核心的产品或系统落子",
      "overseas_pain_point": "点出该方案在海外市场暴露的用户体验、本地化或合规痛点",
      "coloros_reusable": "给出 ColorOS 团队可直接借鉴或差异化反超的 OS 规划动作"
    }
  },
  "business_section": {
    "items": [
      {
        "title": "科技商业/跨国合规动态一",
        "fact": "客观事实速递",
        "lens_tag": "商业合规",
        "lens_analysis": "深度洞察",
        "metric_badge": null,
        "sources": [{"title": "来源名", "url": "https://..."}]
      },
      {
        "title": "科技商业/跨国合规动态二",
        "fact": "客观事实速递",
        "lens_tag": "商业合规",
        "lens_analysis": "深度洞察",
        "metric_badge": null,
        "sources": [{"title": "来源名", "url": "https://..."}]
      }
    ]
  },
  "film_section": {
    "badges": [
      {"label": "烂番茄 91%", "tone": "green"},
      {"label": "新片预告", "tone": "blue"},
      {"label": "颁奖季风向", "tone": "gold"}
    ],
    "items": [
      {
        "title": "影视与文娱动态一",
        "fact": "客观事实速递",
        "lens_tag": "商业合规",
        "lens_analysis": "产业与档期/受众洞察",
        "metric_badge": "可选票房/评分标签",
        "sources": [{"title": "来源名", "url": "https://..."}]
      },
      {
        "title": "影视与文娱动态二",
        "fact": "客观事实速递",
        "lens_tag": "交互范式",
        "lens_analysis": "内容与发行洞察",
        "metric_badge": null,
        "sources": [{"title": "来源名", "url": "https://..."}]
      }
    ],
    "comparison_title": "对比表标题（早报：北美昨日票房 Top 5 / 晚报：亚洲院线热度与口碑对比）",
    "comparison_source": "数据来源说明",
    "comparison_rows": [
      {"name": "影片名", "metric_text": "$12.4M", "percent": 100, "sub_note": "+14% · 第3天"},
      {"name": "影片名", "metric_text": "$8.1M", "percent": 65, "sub_note": "-5% · 第10天"},
      {"name": "影片名", "metric_text": "$5.3M", "percent": 43, "sub_note": "+2% · 第17天"}
    ]
  },
  "dedup_topics": [
    "简短概括本期报道的核心事件 1（用于未来 7 天去重）",
    "简短概括本期报道的核心事件 2",
    "简短概括本期报道的核心事件 3",
    "简短概括本期报道的核心事件 4",
    "简短概括本期报道的核心事件 5"
  ]
}
```
注意：`ai_section.items` 必须为 2–3 条（加 `headline` 共 3–4 条）；`terminal_section.items` 必须为 1–2 条；`business_section.items` 必须为 2 条；`film_section.items` 必须为 2–3 条；`film_section.comparison_rows` 必须为 3–5 条；`badges.tone` 仅限 `gold` / `green` / `blue` / `red` / `slate`。"""


def build_user_prompt(
    edition_key: EditionKey,
    date_str: str,
    scraped_context: str,
    dedup_block: str,
) -> str:
    """Assemble the complete user prompt for Gemini generation."""
    edition_cn = EDITION_LABELS[edition_key]
    positioning = MORNING_POSITIONING if edition_key == "morning" else EVENING_POSITIONING

    return f"""请为北京时间 **{date_str}** 撰写本期《每日科技与影视{edition_cn}》。

{positioning}

---

### 硬核实抓上下文（优先级最高，严禁篡改）
{scraped_context}

---

### 过去 7 天已报道主题（严禁重复）
{dedup_block}

---

{JSON_OUTPUT_SCHEMA_GUIDE}

请先结合 Google Search Grounding 核实今日（{date_str} 及过去 24 小时）最新一手事实与权威参考链接，再严格按上述 JSON 结构输出唯一 JSON 对象。"""
