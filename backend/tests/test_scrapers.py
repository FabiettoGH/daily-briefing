"""Unit tests for authoritative web scrapers (The Numbers & Hugging Face Daily Papers)."""

from __future__ import annotations

from backend.scrapers import parse_hf_papers_html, parse_the_numbers_html


THE_NUMBERS_FIXTURE = """
<html>
  <body>
    <h1>Daily Box Office Chart for Thursday, December 10, 2026</h1>
    <table id="box_office_daily_chart">
      <tr>
        <th>Rank</th><th>Prev</th><th>Movie</th><th>Distributor</th>
        <th>Gross</th><th>%YD</th><th>%LW</th><th>Theaters</th>
        <th>Per Theater</th><th>Total Gross</th><th>Days</th>
      </tr>
      <tr>
        <td>1</td><td>(1)</td><td><a href="/movie/SciFi">Dune Horizon</a></td>
        <td>Warner Bros.</td><td>$12,450,000</td><td>+14%</td><td>-22%</td>
        <td>4,120</td><td>$3,022</td><td>$118,400,000</td><td>7</td>
      </tr>
      <tr>
        <td>2</td><td>(2)</td><td><a href="/movie/Action">Night Runner</a></td>
        <td>Universal</td><td>$7,820,000</td><td>-4%</td><td>-31%</td>
        <td>3,650</td><td>$2,142</td><td>$64,100,000</td><td>14</td>
      </tr>
    </table>
  </body>
</html>
"""

HF_PAPERS_FIXTURE = """
<html>
  <body>
    <article>
      <div class="upvotes">196</div>
      <h3><a href="/papers/2612.01234">Adaptive Vision Token Pruning for Edge Multimodal LLMs</a></h3>
      <p>We reduce mobile VLM memory footprint by 40% without accuracy degradation.</p>
    </article>
    <article>
      <div class="upvotes">142</div>
      <h3><a href="/papers/2612.05678">Low-Rank Speculative Decoding on Consumer GPUs</a></h3>
      <p>Achieves 2.3x speedup on 14B parameter open-weights models.</p>
    </article>
  </body>
</html>
"""


def test_parse_the_numbers_html_extracts_rows() -> None:
    heading, rows = parse_the_numbers_html(THE_NUMBERS_FIXTURE, limit=5)
    assert "December 10, 2026" in heading
    assert len(rows) == 2
    assert rows[0].rank == "1"
    assert rows[0].movie == "Dune Horizon"
    assert rows[0].gross == "$12,450,000"
    assert rows[0].change_pct == "+14%"
    assert rows[0].total_gross == "$118,400,000"
    assert rows[1].movie == "Night Runner"


def test_parse_hf_papers_html_extracts_papers() -> None:
    items = parse_hf_papers_html(HF_PAPERS_FIXTURE, limit=5)
    assert len(items) == 2
    assert items[0].rank == 1
    assert items[0].title == "Adaptive Vision Token Pruning for Edge Multimodal LLMs"
    assert items[0].url == "https://huggingface.co/papers/2612.01234"
    assert items[0].upvotes == "196"
    assert "40%" in items[0].summary
    assert items[1].upvotes == "142"
