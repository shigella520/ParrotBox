package io.github.shigella520.parrotbox;

import io.github.shigella520.parrotbox.render.MarkdownRenderer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MarkdownRendererTest {
    @Test
    void escapesRawHtmlAndScripts() {
        String html = MarkdownRenderer.toHtml("<script>alert(1)</script>\n\n<img src=x onerror=alert(1)>");
        assertThat(html).doesNotContain("<script").doesNotContain("<img");
        assertThat(html).contains("&lt;script&gt;alert(1)&lt;/script&gt;");
    }

    @Test
    void linksOnlyHttpUrlsAndCannotBreakAttributes() {
        String html = MarkdownRenderer.toHtml("[x](javascript:alert(1)) [y](https://a.example/?q=\"onmouseover=alert(1)) https://b.example/path.");
        assertThat(html).doesNotContain("href=\"javascript");
        assertThat(html).doesNotContain("\"onmouseover");
        assertThat(html).contains("<a href=\"https://b.example/path\"");
        // The trailing period stays outside the link.
        assertThat(html).contains("</a>.");
    }

    @Test
    void rendersCommonSummaryStructure() {
        String markdown = """
                ## 本周要点

                1. 第一条 **重点**
                2. 第二条 `code`

                - 甲
                - 乙

                > 引用一句话

                | 成员 | 消息数 |
                | --- | ---: |
                | 张三 | 12 |
                | 李四 \\| 王五 | 8 |
                """;
        String html = MarkdownRenderer.toHtml(markdown);
        assertThat(html).contains("<h2>本周要点</h2>");
        assertThat(html).contains("<ol><li>第一条 <strong>重点</strong></li><li>第二条 <code>code</code></li></ol>");
        assertThat(html).contains("<ul><li>甲</li><li>乙</li></ul>");
        assertThat(html).contains("<blockquote><p>引用一句话</p></blockquote>");
        assertThat(html).contains("<th>成员</th><th>消息数</th>");
        assertThat(html).contains("<td>李四 | 王五</td><td>8</td>");
    }

    @Test
    void codeSpansAreNotFormatted() {
        String html = MarkdownRenderer.toHtml("`**not bold** https://x.example`");
        assertThat(html).isEqualTo("<p><code>**not bold** https://x.example</code></p>");
    }

    @Test
    void plainTextDropsMarkupLinksAndCode() {
        String text = MarkdownRenderer.toPlainText("""
                # 标题
                - **重点** 见 [文档](https://x.example) https://y.example
                ```
                secret code
                ```
                | a | b |
                | --- | --- |
                | 1 | 2 |
                """);
        assertThat(text).isEqualTo("标题\n重点 见 文档\na，b\n1，2");
    }
}
