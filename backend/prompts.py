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
    "档期口碑": ("#FFE4E6", "#BE123C"),
    "颁奖影展": ("#FEF9C3", "#A16207"),
}

SYSTEM_INSTRUCTION = """你是一位资深的科技产业分析师兼影视文娱观察主编，负责为一位深耕智能终端/OS 产品规划与 AI 工作流的个人读者撰写高密度、零废话、数据可核验的《每日科技与影视早晚报》。

你必须严格遵守以下编辑铁律与输出契约：
1. 【严禁凭空猜数】所有票房金额、股价涨跌幅、模型跑分、GitHub Star、Hugging Face Upvotes、烂番茄/Metacritic/Letterboxd 评分，必须 100% 源自注入的「实时素材 / 硬核实抓上下文」（你没有联网能力，只能使用其中出现的事实与数字）。若某项指标无法查实，必须写「暂未公布」或改选有确凿数据的指标，严禁编造或估算数字！
2. 【严格去重】严格核对注入的「过去 7 天已报道主题清单」，凡是已报道过的核心事件严禁复读，除非最近 24 小时出现实质性重大新进展。
3. 【双层透镜规范】每条资讯（AI / 终端 / 商业 / 影视）必须严格拆分为：
   - `fact`（将渲染为【事实速递】）：客观、精炼交代核心事实与关键量化数字（60–120 字），只写素材里出现的事实。
   - `lens_tag`（胶囊标签）：从 `工作流重塑` / `交互范式` / `商业合规` / `终端卡位` / `档期口碑` / `颁奖影展` 中选；影视奖项/电影节/年度十佳榜单优先使用 `颁奖影展`，票房与口碑策略使用 `档期口碑`。
   - `lens_analysis`：从所选标签出发给出一针见血的判断，**30–70 字，先给结论、再给理由，一句话说完**；必须给出 fact 里没有的判断——这件事对产品/竞争格局/成本/风险/用户意味着什么，不得复述事实；禁止空话套话（如「新常态」「范式转移」「标志着」「赋能」「重塑格局」「引爆」「展现出」「表明」），不得引入素材中没有的技术细节或数字，判断需标明是推断（可用「或将」「可能」「有望」），**不要每条都以「意味着」开头，句式要有变化**；不得凭空归因（如「宏观避险情绪」「资金回流」等素材里没有的原因）。
4. 【终端板块硬约束】
   - 仅收录：新机发布、重大可靠曝光、大版本 OS 更新（如 iOS / Android / One UI / HarmonyOS / HyperOS / Pixel / 三星 / 苹果 / 华为 / 小米 / vivo / 荣耀等）。
   - **严禁收录任何 OPPO 既有产品**（包括 Find / Reno / K / A 系列及已发布 ColorOS 旧版本）。
   - `coloros_insight` 三段必须各自基于本期终端资讯的事实推导，不得出现素材中没有的政企/渠道等臆测；每段不超过 70 字。
   - 结尾必须固定生成 `coloros_insight`（「📱 竞品对标与 OS 规划启示」），严格包含三段式短内容：`competitor_action`（竞品动作）、`overseas_pain_point`（海外痛点）、`coloros_reusable`（ColorOS 可复用）。
5. 【首屏速读字数硬约束】
   - `kpis` 严格为 3 项，每项含 `label`（≤10 字）、`value`（精炼数字/百分比，≤12 字符）、`sub`（简短副标，≤14 字）。
   - `highlights` 严格为 3 条，每条 **30–40 个汉字**，**每条只写一件事、一个主体**，严禁把两个不相干的事件用逗号拼在一条里；顺序固定：①AI 头条 ②终端或商业最重要的一条 ③影视最重要的一条。数字一律使用阿拉伯数字（如 3.70M 美元、+1.09%），不要用「三百七十万」「百分之一点五」这类中文数字。
6. 【严格 JSON 输出】只输出一个合法、可被 `json.loads` 直接解析的 JSON 对象，不要附加任何解释性前缀或后缀文字。"""


MORNING_POSITIONING = """### 本期定位：早报（北京时间 08:30）
- **核心关注时区与信源**：欧美隔夜一手发布 + 流媒体/数字版新上线日历 +（按事件触发的）重磅新片首支预告与首波口碑异动 + 颁奖影展 +（仅周一大盘汇总或重大异动时的）北美票房。
- **🤖 AI 前沿与开发者生态（3–4 条，含 1 条「🌟 AI 头条主卡」）**：
  - 优先覆盖 OpenAI / Google DeepMind / Anthropic 隔夜一手发布、API/定价变动、重大安全/评测报告；
  - 覆盖 Artificial Analysis 跑分变化、Hugging Face 新上线热门开源模型；
  - **强制要求**：本板块至少有 1 条包含来自 GitHub / Hugging Face / Artificial Analysis 的明确量化实测数据，并填入 `metric_badge`。
- **📱 智能终端与竞品情报（1–2 条）**：
  - 聚焦欧美隔夜发布的旗舰新机、可靠供应链/FCC 重大曝光或 iOS / Android / One UI 等大版本 OS 更新；
  - **严禁收录 OPPO 既有产品**；结尾附带 `coloros_insight`（竞品动作 / 海外痛点 / ColorOS 可复用）。
- **🌐 科技商业与跨国合规（2 条）**：
  - **【股票从严过滤】** 仅当上方素材出现「今日股市显著异动」（大盘 ≥±1.5% 或个股 ≥±3.0%）、或发生重大财报爆雷/暴涨、历史市值里程碑、重大并购时才报道股市行情；
  - **其余平淡交易日严禁把常规收盘涨跌写成凑数新闻**，2 条均聚焦科技巨头财报/融资/并购、芯片供应链或美欧 AI/反垄断/隐私/App Store 监管动态。
- **🎬 影视与文娱工业全景（2–4 条）**：
  - **【已移除重复度高的豆瓣热映榜，改用以下高新鲜度栏目】**：
    1. **【核心日常】流媒体 / 数字版（VOD）新上线日历**：重点追踪 Netflix / Apple TV+ / Max / Disney+ / Prime Video / 数字版近期刚上线或本周即将上线的热门电影，写明平台与上线日期；
    2. **【有内容再推】重磅新片首支预告 & 首波口碑异动**：仅当素材中出现值得关注的大导/知名厂牌（A24/Neon/迪士尼/华纳/索尼等）首支预告，或烂番茄/Metacritic/Letterboxd 首波口碑开分显著异动时才入选，**没有重磅动态就不要硬凑**；
    3. **影视工业与颁奖影展（有则推）**：导演/主创重磅新作官宣、片厂战略变革，以及恰逢奥斯卡/金球/BAFTA/三大电影节/年度十佳榜单发布时的奖项进展；
  - **【票房克制规则】** 仅在周一早报（周末结束后统一汇总）或出现「特别票房异动」（破亿大关/开画破纪录/重大黑马）时才报道票房；其余时间**不要写日常单日票房流水账**；
  - 若素材提供周末票房/特别异动表，系统会自动替换 `comparison_rows`；没有明确可对比数字时直接设 `comparison_rows: []`（勿硬凑）。"""


EVENING_POSITIONING = """### 本期定位：晚报（北京时间 18:30）
- **核心关注时区与信源**：亚太与欧洲日内发酵 + 流媒体/数字版新上线日历 +（有内容再推的）重磅预告/首波口碑/颁奖影展动态。
- **🤖 AI 前沿与开发者生态（3–4 条，含 1 条「🌟 AI 头条主卡」）**：
  - 优先覆盖 GitHub Trending 今日飙升工程项目、Hugging Face 端侧/轻量化开源模型、下方注入的 **Hugging Face Daily Papers 今日论文榜**，以及 Hacker News 热议的 AI 工程实践；
  - **强制要求**：本板块至少有 1 条包含来自 GitHub / Hugging Face / Artificial Analysis 的明确量化实测数据（如 Stars、Upvotes、延迟/吞吐/评测分），并填入 `metric_badge`；（每周日晚报系统会自动附加「每周 AI 开源飙升榜 Top 5」对比图，平时无需填）。
- **📱 智能终端与竞品情报（1–2 条）**：
  - 聚焦亚太/欧洲日内新机发布、工信部/3C/海外渠道重大曝光或大版本 OS 公测更新；
  - **严禁收录 OPPO 既有产品**；结尾附带 `coloros_insight`（竞品动作 / 海外痛点 / ColorOS 可复用）。
- **🌐 科技商业与跨国合规（2 条）**：
  - **【股票从严过滤】** 仅当上方出现「今日股市显著异动」（恒生科技/上证等 ≥±1.5% 或腾讯/阿里/小米等 ≥±3.0%）或重大财报/并购/融资冲击时才报道股市；平时不报常规涨跌，聚焦亚太/欧洲科技商业、半导体供应链与跨国监管。
- **🎬 影视与文娱工业全景（2–4 条）**：
  - **【已移除重复度高的豆瓣热映口碑榜】**：
    1. **【核心日常】流媒体 / 数字版（VOD）新上线日历**：优先覆盖华语及国际热门电影登陆 Netflix / Apple TV+ / Max / Disney+ / 数字版 / 国内平台的上线日期与看点；
    2. **【有内容再推】重磅新片首支预告 & 首波口碑异动**：仅当有值得关注的新片定档/首支预告或烂番茄/Metacritic 首波口碑爆冷/大爆时收录，**没有就跳过不硬凑**；
    3. **电影节与颁奖季（有则推）**：恰逢金马/金像/金鸡/戛纳/威尼斯/柏林/奥斯卡或年度十佳榜单发布时优先收录；
  - **【票房克制规则】** 不做日常单日票房流水账复读（严禁复读北美旧日榜），仅在有突破性档期纪录/破亿节点时才顺带提及票房；
  - 无硬数据覆盖且无具体可量化榜单时，`comparison_rows` 设为空数组 `[]`（勿硬凑）。"""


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
      "sources": [{"title": "来源站点名称", "url": "https://..."}]
    },
    "items": [
      {
        "title": "AI 资讯标题",
        "fact": "客观事实速递",
        "lens_tag": "交互范式",
        "lens_analysis": "深度洞察",
        "metric_badge": "可选量化徽章或 null",
        "sources": [{"title": "来源名", "url": "https://..."}]
      }
    ]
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
        "title": "科技商业/跨国合规动态一（仅重大异动时报股市）",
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
      {"label": "新片预告", "tone": "blue"},
      {"label": "流媒体上线", "tone": "green"},
      {"label": "颁奖/影展", "tone": "gold"}
    ],
    "items": [
      {
        "title": "重点新片预告/定档或流媒体上线动态",
        "fact": "客观事实速递（含具体片名、平台/档期与主创）",
        "lens_tag": "档期口碑",
        "lens_analysis": "档期策略、宣发或发行窗口洞察",
        "metric_badge": "如: 12月18日 Netflix上线 或 首支官方预告",
        "sources": [{"title": "来源名", "url": "https://..."}]
      },
      {
        "title": "影视工业/奖项榜单或电影节动态",
        "fact": "客观事实速递",
        "lens_tag": "颁奖影展",
        "lens_analysis": "产业趋势、审美风向或制片模式洞察",
        "metric_badge": null,
        "sources": [{"title": "来源名", "url": "https://..."}]
      }
    ],
    "comparison_title": "对比表标题（仅周一早报周末票房或特别票房异动时填写，其余留空）",
    "comparison_source": "数据来源说明（无表格时留空）",
    "comparison_rows": []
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
注意：`ai_section.items` 必须为 2–3 条（加 `headline` 共 3–4 条）；`terminal_section.items` 必须为 1–2 条；`business_section.items` 必须为 2 条；`film_section.items` 必须为 2–4 条；`film_section.comparison_rows` 为 0 条或 3–5 条（无合适定量对比可为空数组 `[]`）；`badges.tone` 仅限 `gold` / `green` / `blue` / `red` / `slate`。"""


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

### 实时素材与硬核实抓上下文（你唯一可用的事实来源，优先级最高，严禁篡改）
{scraped_context}

---

### 过去 7 天已报道主题（严禁重复）
{dedup_block}

---

{JSON_OUTPUT_SCHEMA_GUIDE}

写作与核验纪律（无联网模式）：
1. 只能从上方素材中挑选并改写事实；`sources` 必须是素材里出现的 <URL>（原样复制，不得编造），优先一手来源（官方博客/厂商/行业媒体原站），其次才是聚合转载〔媒体名〕；`sources[].title` 写媒体或站点名；
2. 素材里没有的数字（票房、涨跌幅、Stars、评分等）一律不写或写「暂未公布」；`kpis` 必须从「KPI 候选」中挑 3 项（无股市异动或非周末票房日，就从 AI/开源/论文/影视奖项或口碑候选中挑，不要编造行情/票房 KPI），label/value/sub 原样使用；
3. **不得拼接不同事件**：一条资讯只能整合同一事件的素材；产品/型号/公司名与素材字面完全一致（例如素材里是 GPT-6 Cyber 就不能写成 GPT-6.3 Astra）；片名以素材原文为准，只有素材里出现过中文片名才用中文，否则保留英文原名；
4. **厂商自述不是事实**：宣传性数据（如「减少 99%」「提升 X 倍」）必须加「官方称 / 项目称」；不得写素材中没有的因果推断与技术细节；
5. 时间要求：早报优先最近 24–48 小时的重点素材（颁奖/电影节/年度榜单放宽至 72 小时），晚报优先当日重点素材，素材带时间戳的请核对；与「过去 7 天已报道主题」重复的不要再选；
6. 英文标题翻译提炼为中文，同一事件多信源合并；严禁收录 OPPO 既有产品，忽略与科技/影视无关或不适宜内容；
7. 若某板块素材不足，宁可减少到条数下限，也不要编造或凑日常股票/日票房流水账。

请严格按上述 JSON 结构输出唯一 JSON 对象。"""
