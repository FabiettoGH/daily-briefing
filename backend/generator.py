"""Gemini content generation via google-genai SDK (optional Search Grounding; default: grounded by injected multi-source context)."""

from __future__ import annotations

import json
import logging
import re
import time
from typing import Any

from pydantic import ValidationError

from backend.config import EditionKey, Settings, build_generate_config, text_model_fallback_chain
from backend.models import BriefingContent, SourceLink
from backend.prompts import SYSTEM_INSTRUCTION, build_user_prompt

logger = logging.getLogger(__name__)

FALLBACK_MODEL = "gemini-3.5-flash-lite"


def extract_json_object(raw_text: str) -> str:
    """Extract a standalone JSON object from LLM text (handles markdown code fences)."""
    text = (raw_text or "").strip()
    if not text:
        raise ValueError("Model returned empty response text.")

    fence_match = re.search(r"```(?:json)?\s*(\{.*?\})\s*```", text, flags=re.DOTALL | re.IGNORECASE)
    if fence_match:
        return fence_match.group(1).strip()

    first_brace = text.find("{")
    last_brace = text.rfind("}")
    if first_brace != -1 and last_brace > first_brace:
        return text[first_brace : last_brace + 1].strip()

    raise ValueError("No JSON object boundaries found in model output.")


def _extract_grounding_links(response: Any) -> list[SourceLink]:
    """Pull verified web sources from Gemini Grounding metadata if present."""
    links: list[SourceLink] = []
    seen: set[str] = set()
    candidates = getattr(response, "candidates", None) or []
    for cand in candidates:
        gm = getattr(cand, "grounding_metadata", None)
        if gm is None:
            continue
        chunks = getattr(gm, "grounding_chunks", None) or []
        for chunk in chunks:
            web = getattr(chunk, "web", None)
            if web is None:
                continue
            url = str(getattr(web, "uri", "") or "").strip()
            title = str(getattr(web, "title", "") or "参考来源").strip()
            if not url or url in seen:
                continue
            try:
                links.append(SourceLink(title=title, url=url))
                seen.add(url)
            except ValidationError:
                continue
    return links


def _backfill_sources(content: BriefingContent, grounding_links: list[SourceLink]) -> BriefingContent:
    """Ensure sections benefit from grounded web links when model omits explicit URLs."""
    if not grounding_links:
        return content

    all_items = [
        content.ai_section.headline,
        *content.ai_section.items,
        *content.terminal_section.items,
        *content.business_section.items,
        *content.film_section.items,
    ]
    cursor = 0
    for item in all_items:
        if not item.sources and cursor < len(grounding_links):
            item.sources.append(grounding_links[cursor])
            cursor += 1
    return content


def generate_briefing(
    settings: Settings,
    edition_key: EditionKey,
    date_str: str,
    scraped_context: str,
    dedup_block: str,
) -> BriefingContent:
    """Invoke Gemini via google-genai with Hydrogen XHIGH thinking & 3-tier fallback."""
    if not settings.gemini_api_key:
        raise RuntimeError(
            "GEMINI_API_KEY is not set. Configure it in GitHub Repository Secrets or your environment."
        )

    from google import genai
    from google.genai import types

    client = genai.Client(
        api_key=settings.gemini_api_key,
        http_options=types.HttpOptions(timeout=300_000),
    )
    base_prompt = build_user_prompt(
        edition_key=edition_key,
        date_str=date_str,
        scraped_context=scraped_context,
        dedup_block=dedup_block,
    )

    use_grounding = settings.enable_google_search
    models_to_try = text_model_fallback_chain(settings.gemini_model)
    model_idx = 0

    def make_config(cur_model: str) -> "types.GenerateContentConfig":
        tools = [types.Tool(google_search=types.GoogleSearch())] if use_grounding else None
        return build_generate_config(
            cur_model,
            system_instruction=SYSTEM_INSTRUCTION,
            thinking_level=settings.gemini_briefing_thinking,
            temperature=0.35,
            response_mime_type=None if use_grounding else "application/json",
            tools=tools,
        )

    prompt_to_send = base_prompt
    last_error: Exception | None = None
    total_attempts = max(settings.max_generation_attempts, len(models_to_try) + 2)

    for attempt in range(1, total_attempts + 1):
        model_name = models_to_try[model_idx]
        logger.info(
            "Calling Gemini model=%s (thinking=%s, grounding=%s, attempt=%d/%d)...",
            model_name,
            settings.gemini_briefing_thinking,
            use_grounding,
            attempt,
            total_attempts,
        )
        try:
            response = client.models.generate_content(
                model=model_name,
                contents=prompt_to_send,
                config=make_config(model_name),
            )
        except Exception as exc:
            err_msg = str(exc)
            low = err_msg.lower()
            last_error = exc
            if use_grounding and (
                "grounding" in low or "billing" in low or "permission_denied" in low or "403" in err_msg
                or "google_search" in low
            ):
                logger.warning("Search Grounding unavailable (%s); retrying without it.", err_msg[:200])
                use_grounding = False
                continue
            quota_hit = any(k in low for k in ("429", "resource_exhausted", "quota"))
            transient = quota_hit or any(
                k in low for k in ("503", "unavailable", "500", "504", "deadline", "overloaded")
            )
            if transient and attempt < total_attempts:
                if model_idx + 1 < len(models_to_try) and (quota_hit or attempt >= 2):
                    model_idx += 1
                    logger.warning("Switching text model to fallback %s (%s)", models_to_try[model_idx], err_msg[:140])
                    time.sleep(3 if quota_hit else 10)
                else:
                    wait = 15 * attempt
                    logger.warning("Transient Gemini error (%s); retrying in %ds.", err_msg[:200], wait)
                    time.sleep(wait)
                continue
            if attempt >= total_attempts:
                break
            raise

        raw_text = getattr(response, "text", None) or ""
        try:
            json_str = extract_json_object(raw_text)
            parsed_dict = json.loads(json_str)
            validated = BriefingContent.model_validate(parsed_dict)
            grounding_links = _extract_grounding_links(response)
            return _backfill_sources(validated, grounding_links)
        except (ValueError, json.JSONDecodeError, ValidationError) as exc:
            last_error = exc
            logger.warning("Attempt %d JSON validation failed (%s): %s", attempt, model_name, exc)
            prompt_to_send = (
                f"{base_prompt}\n\n"
                "### 上一次输出格式校验失败，请修复后仅输出合法 JSON\n"
                f"错误信息：{exc}\n"
                "请确保：\n"
                "1. 仅输出纯 JSON 对象，不包含 Markdown 说明文字；\n"
                "2. kpis 严格 3 项，highlights 严格 3 条；\n"
                "3. ai_section.items 为 2–3 条，terminal_section.items 为 1–2 条，business_section.items 为 2 条；\n"
                "4. film_section.items 为 2–4 条，comparison_rows 为 0 条或 3–5 条。"
            )

    from backend.fallback_llm import call_fallback_text

    fallback_prompt = (
        f"{prompt_to_send}\n\n"
        "请严格按照以下 JSON Schema 输出纯 JSON 对象（不要输出 Markdown 代码块或任何解释）：\n"
        f"{json.dumps(BriefingContent.model_json_schema(), ensure_ascii=False)}"
    )
    for fb_attempt in range(1, 3):
        fb_res = call_fallback_text(
            settings,
            system_instruction=BRIEFING_SYSTEM_INSTRUCTION,
            user_prompt=fallback_prompt,
            temperature=0.2,
            json_mode=True,
        )
        if fb_res is None:
            break
        fb_raw, fb_label = fb_res
        try:
            json_str = extract_json_object(fb_raw)
            parsed_dict = json.loads(json_str)
            validated = BriefingContent.model_validate(parsed_dict)
            logger.info("Generated briefing JSON via 4th-tier fallback (%s).", fb_label)
            return validated
        except (ValueError, json.JSONDecodeError, ValidationError) as exc:
            last_error = exc
            logger.warning("Fallback JSON validation failed (%s #%d): %s", fb_label, fb_attempt, exc)
            fallback_prompt = (
                f"{base_prompt}\n\n"
                f"上一次 JSON 校验失败：{exc}\n"
                "请严格按以下 Schema 修复后仅输出纯 JSON 对象：\n"
                f"{json.dumps(BriefingContent.model_json_schema(), ensure_ascii=False)}"
            )

    raise RuntimeError(
        f"Failed to generate valid briefing JSON after {total_attempts} attempts: {last_error}"
    )


def build_mock_briefing(edition_key: EditionKey, date_str: str) -> BriefingContent:
    """Offline fixture generator used for local dry-runs, CI smoke tests, and previews."""
    if edition_key == "morning":
        return BriefingContent.model_validate(
            {
                "kpis": [
                    {"label": "纳指收盘", "value": "+1.18%", "sub": "半导体与云领涨"},
                    {"label": "北美单日冠军", "value": "$12.4M", "sub": "The Numbers 实抓"},
                    {"label": "AA 推理吞吐", "value": "168 t/s", "sub": "首字延迟 0.36s"},
                ],
                "highlights": [
                    "Anthropic 推出新一轮长上下文工具调用优化，复杂仓库代码修复通过率环比提升 11%。",
                    "三星新一代旗舰曝光离线多模态语义检索架构，强化欧盟隐私合规下的本地图片理解。",
                    "北美昨日院线大盘环比回暖 14%，科幻口碑续作以 1,240 万美元连续三日稳居日冠。",
                ],
                "ai_section": {
                    "headline": {
                        "title": "Anthropic 强化代理工具调用可靠性，长链条代码任务延迟显著收窄",
                        "fact": "Anthropic 隔夜向 API 开发者开放新一轮结构化工具调用与上下文缓存增强，官方与第三方评测显示 100K 以上上下文场景的首字延迟下降约 22%，多步骤工具调用失败率明显收敛。",
                        "lens_tag": "工作流重塑",
                        "lens_analysis": "当工具调用稳定度跨过生产阈值，研发团队可将原本分散在脚本与人工复核中的回归验收直接收口进自动化 Agent 流水线。",
                        "metric_badge": "Artificial Analysis · 168 tok/s · TTFT 0.36s",
                        "sources": [
                            {"title": "Anthropic News", "url": "https://www.anthropic.com/news"},
                            {"title": "Artificial Analysis", "url": "https://artificialanalysis.ai/"},
                        ],
                    },
                    "items": [
                        {
                            "title": "Hugging Face 开源推理框架更新 FP8 量化路径，单卡吞吐再提一档",
                            "fact": "Hugging Face 开源推理生态发布新一版量化调度补丁，针对 7B–14B 级开源权重优化 KV Cache 显存占用，实测单张消费级显卡并发吞吐提升约 28%。",
                            "lens_tag": "工作流重塑",
                            "lens_analysis": "低成本单卡高吞吐直接拉低私有化代码与文档检索门槛，中小团队自建轻量 Agent 节点的边际成本继续下探。",
                            "metric_badge": "GitHub +2.4k ★ · 单卡吞吐 +28%",
                            "sources": [{"title": "Hugging Face", "url": "https://huggingface.co/models"}],
                        },
                        {
                            "title": "Google DeepMind 公布多模态实时交互基准，端到端语音打断更自然",
                            "fact": "DeepMind 发布针对低延迟全双工语音与屏幕理解的新一代评测集，重点衡量连续插话、跨模态指代与复杂视觉界面操作准确率。",
                            "lens_tag": "交互范式",
                            "lens_analysis": "评价体系从静态问答转向实时打断与屏幕共视，意味着下一代系统级语音助手将真正具备桌面与移动端副驾能力。",
                            "metric_badge": "多模态实时基准公开",
                            "sources": [{"title": "Google DeepMind", "url": "https://deepmind.google/"}],
                        },
                    ],
                },
                "terminal_section": {
                    "items": [
                        {
                            "title": "三星新一代旗舰与 One UI 大版本曝光端侧离线多模态相册检索",
                            "fact": "海外科技媒体披露三星下一代旗舰与新版 One UI 测试固件正扩大 NPU 本地语义索引范围，支持在完全断网状态下以自然语言组合时间、地点与画面元素检索本地相册与截图。",
                            "lens_tag": "终端卡位",
                            "lens_analysis": "将高频刚需的相册与截图检索完全下沉到端侧，不仅减少云端算力成本，更在欧美强隐私监管市场建立了直观的差异化信任背书。",
                            "metric_badge": "端侧 NPU 离线索引",
                            "sources": [{"title": "SamMobile", "url": "https://www.sammobile.com/"}],
                        }
                    ],
                    "coloros_insight": {
                        "competitor_action": "三星通过 One UI 大版本将端侧 NPU 能力聚焦到离线相册/截图自然语言检索，并用本地零上传作为海外宣传锚点。",
                        "overseas_pain_point": "欧洲与东南亚用户对云端相册 AI 扫描存在强烈隐私顾虑，同时弱网环境下云端识图等待感明显、跨语种混搜准确率偏低。",
                        "coloros_reusable": "ColorOS 可将「端侧零上传隐私徽章」与「截图+相册+便签统一离线语义入口」作为海外大版本主打卖点，优先覆盖英/西/印尼语混合检索。",
                    },
                },
                "business_section": {
                    "items": [
                        {
                            "title": "纳指隔夜收涨 1.18%，AI 推理基础设施资本开支预期再度升温",
                            "fact": "美股隔夜科技权重集体走强，纳斯达克综合指数收涨 1.18%，云厂商与定制推理芯片板块领涨，市场围绕下一季度数据中心推理侧 CapEx 指引展开新一轮重估。",
                            "lens_tag": "商业合规",
                            "lens_analysis": "资本市场关注焦点正从单纯的训练算力军备竞赛转向推理单位成本与真实 API 商业化留存率。",
                            "metric_badge": "NASDAQ +1.18%",
                            "sources": [{"title": "Reuters Tech", "url": "https://www.reuters.com/technology/"}],
                        },
                        {
                            "title": "欧盟监管机构就移动生态默认助手与跨应用互操作发布新征询意见",
                            "fact": "欧盟委员会依据数字市场法案（DMA）框架发布新一轮技术合规指引征询，要求守门人平台在系统级默认 AI 助手切换、第三方浏览器引擎与数据导出接口上保持更低摩擦。",
                            "lens_tag": "商业合规",
                            "lens_analysis": "欧盟互操作规则正在重塑手机系统入口分发权，出海终端厂商需提前设计可插拔的海外 AI 助手与合规同意流。",
                            "metric_badge": "EU DMA 合规更新",
                            "sources": [{"title": "European Commission", "url": "https://digital-markets-act.ec.europa.eu/"}],
                        },
                    ]
                },
                "film_section": {
                    "badges": [
                        {"label": "北美大盘 +14%", "tone": "green"},
                        {"label": "烂番茄 91%", "tone": "gold"},
                        {"label": "颁奖季风向", "tone": "blue"},
                    ],
                    "items": [
                        {
                            "title": "北美昨日院线决算：科幻口碑续作连霸三日，前五影片格局稳固",
                            "fact": f"根据 The Numbers 截至 {date_str} 的北美单日票房统计，榜首科幻续作单日斩获 $12.4M（环比 +14%），大幅领先次席动作惊悚片的 $7.8M，家庭动画与颁奖季剧情片分列三四位。",
                            "lens_tag": "商业合规",
                            "lens_analysis": "优质 IMAX/杜比等特效厅高票价占比继续拉高头部影片单馆产出，中等体量常规厅影片对社交媒体长尾口碑的依赖进一步加剧。",
                            "metric_badge": "The Numbers 实抓",
                            "sources": [
                                {
                                    "title": "The Numbers",
                                    "url": "https://www.the-numbers.com/daily-box-office-chart",
                                }
                            ],
                        },
                        {
                            "title": "A24 颁奖季新片释出正式预告，烂番茄先期媒体新鲜度维持 91%",
                            "fact": "独立厂牌 A24 公布冲奥剧情新作正式预告片并敲定北美扩映节奏，影评人普遍肯定其剪辑张力与主演表现，早期口碑迅速助推点映场次预售走高。",
                            "lens_tag": "交互范式",
                            "lens_analysis": "独立厂牌通过高辨识度预告切片与点映口碑发酵的精细化发行策略，正在以极低宣发预算撬动高粘性影迷群体。",
                            "metric_badge": "Rotten Tomatoes 91%",
                            "sources": [{"title": "Rotten Tomatoes", "url": "https://www.rottentomatoes.com/"}],
                        },
                    ],
                    "comparison_title": "北美昨日票房 Top 4 决算对比（示例）",
                    "comparison_source": "数据源：The Numbers（离线演练样例）",
                    "comparison_rows": [
                        {"name": "科幻续作 A", "metric_text": "$12.4M", "percent": 100, "sub_note": "+14% · 第3天"},
                        {"name": "动作惊悚 B", "metric_text": "$7.8M", "percent": 63, "sub_note": "-4% · 第10天"},
                        {"name": "合家欢动画 C", "metric_text": "$5.1M", "percent": 41, "sub_note": "+8% · 第17天"},
                        {"name": "颁奖季剧情 D", "metric_text": "$2.9M", "percent": 23, "sub_note": "+19% · 扩映"},
                    ],
                },
                "dedup_topics": [
                    "Anthropic 工具调用可靠性与长上下文延迟优化",
                    "Hugging Face FP8 量化单卡推理吞吐提升",
                    "三星新一代旗舰与 One UI 离线多模态相册检索",
                    "欧盟 DMA 移动生态默认 AI 助手互操作征询",
                    "北美院线科幻续作连续三日登顶单日票房",
                ],
            }
        )

    return BriefingContent.model_validate(
        {
            "kpis": [
                {"label": "HF 论文榜首", "value": "196↑", "sub": "端侧视觉压缩新架构"},
                {"label": "恒生科技收盘", "value": "+1.42%", "sub": "端侧与云端板块活跃"},
                {"label": "内地实时日冠", "value": "¥4,620万", "sub": "豆瓣开分 8.3"},
            ],
            "highlights": [
                "Hugging Face 今日论文榜首提出端侧视觉 Token 压缩新法，推理显存直降四成。",
                "小米澎湃系统海外测试版曝光跨设备剪贴板与低功耗通知接力，强化多终端协同体验。",
                "内地院线悬疑口碑新作排片占比升至 31%，豆瓣 8.3 分带动工作日票房逆跌。",
            ],
            "ai_section": {
                "headline": {
                    "title": "HF Daily Papers 登顶：端侧多模态 Token 剪枝将移动端推理显存压降 40%",
                    "fact": "今日 Hugging Face Daily Papers 榜首论文（196 Upvotes）提出自适应视觉 Token 合并机制，在保持多模态文档与 UI 理解精度几乎无损的前提下，将 3B–7B 端侧模型的显存占用压缩约 40%。",
                    "lens_tag": "终端卡位",
                    "lens_analysis": "端侧多模态真正卡脖子的是高分辨率截屏带来的 Token 爆炸，此类无损剪枝方案可直接加速手机端本地识屏 Agent 的常驻化。",
                    "metric_badge": "HF Daily Papers #1 · 196 Upvotes",
                    "sources": [{"title": "Hugging Face Papers", "url": "https://huggingface.co/papers"}],
                },
                "items": [
                    {
                        "title": "GitHub Trending 飙升：轻量级本地 MCP 代理网关单日新增 1.8k Star",
                        "fact": "一款面向个人开发者的开源本地 MCP 路由与权限审计工具今日冲上 GitHub Trending 前列，支持按工具粒度拦截敏感目录读写并生成调用耗时火焰图。",
                        "lens_tag": "工作流重塑",
                        "lens_analysis": "随着日常开发接入的外部工具激增，本地最小权限网关与可观测面板正成为 AI 编程工作流的必备基础设施。",
                        "metric_badge": "GitHub Trending · +1.8k ★/24h",
                        "sources": [{"title": "GitHub Trending", "url": "https://github.com/trending"}],
                    },
                    {
                        "title": "Hacker News 热议：SQLite + 混合向量检索替代重型集群的个人知识库实践",
                        "fact": "一篇关于单文件 SQLite 结合 FTS5 与轻量本地嵌入实现毫秒级百万文档检索的工程长文登上 Hacker News 首页，引发大量关于端侧离线优先架构的讨论。",
                        "lens_tag": "交互范式",
                        "lens_analysis": "离线优先、零运维延迟的本地检索架构与移动端桌面小组件天然契合，显著改善弱网与隐私敏感场景的使用体验。",
                        "metric_badge": "HN 首页 420+ Points",
                        "sources": [{"title": "Hacker News", "url": "https://news.ycombinator.com/"}],
                    },
                ],
            },
            "terminal_section": {
                "items": [
                    {
                        "title": "小米海外 HyperOS 新版测试聚焦多设备低功耗通知接力与桌面镜像",
                        "fact": "亚太及欧洲测试通道流出的新版 HyperOS 更新日志显示，团队重点重构了手机与平板、Windows PC 间的剪贴板同步与通知镜像功耗，并简化首次配对弹窗步骤。",
                        "lens_tag": "终端卡位",
                        "lens_analysis": "跨端互联的胜负手不在功能堆砌，而在于首次连接成功率与后台待机耗电控制。",
                        "metric_badge": "HyperOS 海外测试版",
                        "sources": [{"title": "GSMArena", "url": "https://www.gsmarena.com/"}],
                    }
                ],
                "coloros_insight": {
                    "competitor_action": "小米在海外版 HyperOS 中压低跨设备同步链路功耗并精简配对引导，争夺多屏办公人群。",
                    "overseas_pain_point": "海外用户主力电脑仍以 Windows 与 Mac 混用为主，第三方跨端客户端安装门槛高且频繁掉线劝退。",
                    "coloros_reusable": "ColorOS 可把「扫码即连免配置网页/轻量客户端」与「跨端剪贴板隐私自动过期」做成海外高口碑差异化能力。",
                },
            },
            "business_section": {
                "items": [
                    {
                        "title": "亚太科技板块集体收红，恒生科技涨 1.42%，端侧芯片与云服务活跃",
                        "fact": "今日亚太主要市场收盘表现偏暖，恒生科技指数收涨 1.42%，台股与韩股先进封装及内存产业链个股获资金回流，欧美盘前科技股指期货温和上行。",
                        "lens_tag": "商业合规",
                        "lens_analysis": "产业链对端侧 AI 换机周期与高带宽内存供需节奏的预期正在逐季兑现，硬件供应链定价权保持稳健。",
                        "metric_badge": "恒生科技 +1.42%",
                        "sources": [{"title": "Nikkei Asia", "url": "https://asia.nikkei.com/"}],
                    },
                    {
                        "title": "新加坡与东盟推进跨境 AI 治理互认框架，降低区域 SaaS 落地合规成本",
                        "fact": "新加坡资讯通信媒体发展局联合东盟多国公布生成式 AI 测试与数据跨境互认最新路线图，明确模型评测报告在区域内可复用，减少重复合规审计。",
                        "lens_tag": "商业合规",
                        "lens_analysis": "东南亚是国产终端与互联网出海核心增量区，区域治理互认将直接加快 AI 服务在多国同步上线的节奏。",
                        "metric_badge": "东盟 AI 治理互认",
                        "sources": [{"title": "IMDA Singapore", "url": "https://www.imda.gov.sg/"}],
                    },
                ]
            },
            "film_section": {
                "badges": [
                    {"label": "豆瓣 8.3", "tone": "green"},
                    {"label": "港片排片走高", "tone": "blue"},
                    {"label": "日韩新片口碑", "tone": "gold"},
                ],
                "items": [
                    {
                        "title": "内地院线工作日逆跌：国产悬疑口碑片排片升至 31%，猫眼预测上调",
                        "fact": "灯塔与猫眼实时数据显示，今日内地大盘由豆瓣 8.3 分悬疑新作领跑，单日实时票房突破 4,620 万元，黄金场次上座率显著高于同档期喜剧片。",
                        "lens_tag": "商业合规",
                        "lens_analysis": "工作日逆跌再次验证强口碑中成本类型片的抗周期能力，精准情绪共鸣比单纯明星堆砌更具票房转化率。",
                        "metric_badge": "猫眼/灯塔实时榜 #1",
                        "sources": [{"title": "豆瓣电影", "url": "https://movie.douban.com/"}],
                    },
                    {
                        "title": "香港与日韩影坛：本土现实题材港片延续长线排片，韩国惊悚新作获高赞",
                        "fact": "香港院线本周末预售显示本土社会派剧情片稳居前二；韩国新上映悬疑惊悚片首周观众满意度走高，日本动画剧场版则继续保持强劲周边消费带动。",
                        "lens_tag": "交互范式",
                        "lens_analysis": "东亚市场普遍呈现本土强议题剧情片与高粘性 IP 剧场版双轨并行，影院线下仪式感与社交媒体二创形成闭环。",
                        "metric_badge": "东亚院线观察",
                        "sources": [{"title": "KOFIC", "url": "https://www.koreanfilm.or.kr/"}],
                    },
                ],
                "comparison_title": "亚洲院线今日热度与口碑对比（示例）",
                "comparison_source": "数据源：猫眼/灯塔/豆瓣公开榜单（离线演练样例）",
                "comparison_rows": [
                    {"name": "国产悬疑新作", "metric_text": "¥4,620万", "percent": 100, "sub_note": "排片 31% · 豆瓣 8.3"},
                    {"name": "香港社会剧情片", "metric_text": "¥2,180万", "percent": 47, "sub_note": "上座率领跑 · 豆瓣 8.1"},
                    {"name": "日本动画剧场版", "metric_text": "¥1,640万", "percent": 35, "sub_note": "长尾稳健 · 豆瓣 7.9"},
                    {"name": "韩国悬疑惊悚片", "metric_text": "豆瓣 8.0", "percent": 80, "sub_note": "首周口碑发酵"},
                ],
            },
            "dedup_topics": [
                "HF Daily Papers 端侧多模态 Token 剪枝降显存 40%",
                "GitHub Trending 本地 MCP 权限审计网关飙升",
                "小米海外 HyperOS 跨设备低功耗通知接力测试",
                "新加坡与东盟推进跨境 AI 治理互认框架",
                "内地悬疑口碑新作豆瓣 8.3 带动工作日票房逆跌",
            ],
        }
    )
