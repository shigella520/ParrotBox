package io.github.shigella520.parrotbox.render;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A deliberately small Markdown subset for untrusted caller text. Every character is HTML-escaped before any
 * markup is added, and links are produced only for http(s) URLs, so caller content cannot inject markup or scripts.
 *
 * <p>Supported: headings, paragraphs, bullet and numbered lists, block quotes, fenced code, thematic breaks,
 * pipe tables, bold, italic, inline code, links and bare URLs. Raw HTML and images are shown as text.
 */
public final class MarkdownRenderer {
    private static final Pattern BOLD = Pattern.compile("\\*\\*(?=\\S)(.+?)(?<=\\S)\\*\\*");
    private static final Pattern ITALIC = Pattern.compile("(?<![*\\w])\\*(?=\\S)([^*]+?)(?<=\\S)\\*(?![*\\w])");
    private static final Pattern STRIKE = Pattern.compile("~~(?=\\S)(.+?)(?<=\\S)~~");
    private static final Pattern INLINE_CODE = Pattern.compile("`([^`]+)`");
    private static final Pattern MARKDOWN_LINK = Pattern.compile("\\[([^\\]]+)]\\((https?://[^\\s)]+)\\)");
    private static final Pattern URL = Pattern.compile("(?<![\"'=;])(https?://[^\\s<]+)");
    private static final Pattern ANCHOR = Pattern.compile("<a\\b[^>]*>.*?</a>");
    private static final Pattern CODE_SPAN = Pattern.compile("<code>.*?</code>");
    private static final Pattern ORDERED_ITEM = Pattern.compile("^\\d{1,3}[.)]\\s+(.+)$");
    private static final Pattern BULLET_ITEM = Pattern.compile("^[-*+]\\s+(.+)$");
    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.+?)\\s*#*$");
    private static final Pattern THEMATIC_BREAK = Pattern.compile("^(?:(?:-\\s*){3,}|(?:\\*\\s*){3,}|(?:_\\s*){3,})$");
    private static final Pattern TABLE_DIVIDER = Pattern.compile("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?$");
    private static final Pattern TASK = Pattern.compile("^\\[( |x|X)]\\s+(.+)$");

    private MarkdownRenderer() {
    }

    public static String toHtml(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return "";
        }
        String[] lines = lines(markdown);
        List<String> blocks = new ArrayList<>();
        List<String> paragraph = new ArrayList<>();
        List<String> items = new ArrayList<>();
        String listTag = null;
        List<String> quote = new ArrayList<>();
        int i = 0;
        while (i < lines.length) {
            String line = lines[i].stripTrailing();
            String trimmed = line.strip();

            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                String fence = trimmed.substring(0, 3);
                flushParagraph(blocks, paragraph);
                listTag = flushList(blocks, items, listTag);
                flushQuote(blocks, quote);
                StringBuilder code = new StringBuilder();
                i++;
                while (i < lines.length && !lines[i].strip().startsWith(fence)) {
                    code.append(lines[i]).append('\n');
                    i++;
                }
                blocks.add("<pre><code>" + escape(code.toString().stripTrailing()) + "</code></pre>");
                i++;
                continue;
            }
            if (trimmed.startsWith(">")) {
                flushParagraph(blocks, paragraph);
                listTag = flushList(blocks, items, listTag);
                quote.add(trimmed.substring(1).strip());
                i++;
                continue;
            }
            flushQuote(blocks, quote);
            if (trimmed.isEmpty()) {
                flushParagraph(blocks, paragraph);
                listTag = flushList(blocks, items, listTag);
                i++;
                continue;
            }
            if (trimmed.contains("|") && i + 1 < lines.length && TABLE_DIVIDER.matcher(lines[i + 1].strip()).matches()) {
                flushParagraph(blocks, paragraph);
                listTag = flushList(blocks, items, listTag);
                List<String> header = cells(trimmed);
                List<List<String>> rows = new ArrayList<>();
                i += 2;
                while (i < lines.length && lines[i].strip().contains("|") && !lines[i].isBlank()) {
                    rows.add(cells(lines[i].strip()));
                    i++;
                }
                blocks.add(table(header, rows));
                continue;
            }
            if (THEMATIC_BREAK.matcher(trimmed).matches()) {
                flushParagraph(blocks, paragraph);
                listTag = flushList(blocks, items, listTag);
                blocks.add("<hr>");
                i++;
                continue;
            }
            Matcher heading = HEADING.matcher(trimmed);
            if (heading.matches()) {
                flushParagraph(blocks, paragraph);
                listTag = flushList(blocks, items, listTag);
                String tag = heading.group(1).length() <= 2 ? "h2" : "h3";
                blocks.add("<" + tag + ">" + inline(heading.group(2)) + "</" + tag + ">");
                i++;
                continue;
            }
            Matcher bullet = BULLET_ITEM.matcher(trimmed);
            Matcher ordered = ORDERED_ITEM.matcher(trimmed);
            if (bullet.matches() || ordered.matches()) {
                flushParagraph(blocks, paragraph);
                String tag = bullet.matches() ? "ul" : "ol";
                if (listTag != null && !listTag.equals(tag) && !isIndented(line)) {
                    listTag = flushList(blocks, items, listTag);
                }
                if (listTag == null) {
                    listTag = tag;
                }
                String content = bullet.matches() ? bullet.group(1) : ordered.group(1);
                items.add("<li>" + listItem(content) + "</li>");
                i++;
                continue;
            }
            if (!items.isEmpty() && isIndented(line)) {
                // Continuation of the previous list item.
                int last = items.size() - 1;
                String previous = items.get(last);
                items.set(last, previous.substring(0, previous.length() - "</li>".length()) + " " + inline(trimmed) + "</li>");
                i++;
                continue;
            }
            listTag = flushList(blocks, items, listTag);
            paragraph.add(trimmed);
            i++;
        }
        flushParagraph(blocks, paragraph);
        flushList(blocks, items, listTag);
        flushQuote(blocks, quote);
        return String.join("\n", blocks);
    }

    /** Readable plain text for narration and descriptions: markup removed, one block per line. */
    public static String toPlainText(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return "";
        }
        List<String> out = new ArrayList<>();
        boolean inCode = false;
        for (String raw : lines(markdown)) {
            String trimmed = raw.strip();
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inCode = !inCode;
                continue;
            }
            if (inCode) {
                // Code is not narrated.
                continue;
            }
            if (trimmed.isEmpty() || THEMATIC_BREAK.matcher(trimmed).matches() || TABLE_DIVIDER.matcher(trimmed).matches()) {
                continue;
            }
            String text = trimmed;
            Matcher heading = HEADING.matcher(text);
            if (heading.matches()) {
                text = heading.group(2);
            }
            if (text.startsWith(">")) {
                text = text.replaceFirst("^>+\\s*", "");
            }
            Matcher bullet = BULLET_ITEM.matcher(text);
            if (bullet.matches()) {
                text = bullet.group(1);
            }
            Matcher ordered = ORDERED_ITEM.matcher(text);
            if (ordered.matches()) {
                text = ordered.group(1);
            }
            Matcher task = TASK.matcher(text);
            if (task.matches()) {
                text = task.group(2);
            }
            if (text.contains("|")) {
                text = String.join("，", cells(text));
            }
            text = MARKDOWN_LINK.matcher(text).replaceAll("$1");
            text = text.replaceAll("https?://\\S+", "");
            text = BOLD.matcher(text).replaceAll("$1");
            text = STRIKE.matcher(text).replaceAll("$1");
            text = ITALIC.matcher(text).replaceAll("$1");
            text = INLINE_CODE.matcher(text).replaceAll("$1");
            text = text.replace(' ', ' ').replaceAll("[\\t ]+", " ").strip();
            if (!text.isEmpty()) {
                out.add(text);
            }
        }
        return String.join("\n", out);
    }

    private static boolean isIndented(String line) {
        return line.startsWith("  ") || line.startsWith("\t");
    }

    private static String listItem(String content) {
        Matcher task = TASK.matcher(content);
        if (task.matches()) {
            boolean done = !task.group(1).isBlank();
            return "<span class=\"task\" aria-hidden=\"true\">" + (done ? "☑" : "☐") + "</span> " + inline(task.group(2));
        }
        return inline(content);
    }

    private static List<String> cells(String row) {
        String value = row.strip();
        if (value.startsWith("|")) {
            value = value.substring(1);
        }
        if (value.endsWith("|") && !value.endsWith("\\|")) {
            value = value.substring(0, value.length() - 1);
        }
        List<String> cells = new ArrayList<>();
        for (String cell : value.split("(?<!\\\\)\\|", -1)) {
            cells.add(cell.replace("\\|", "|").strip());
        }
        return cells;
    }

    private static String table(List<String> header, List<List<String>> rows) {
        StringBuilder html = new StringBuilder("<div class=\"table-wrap\"><table><thead><tr>");
        for (String cell : header) {
            html.append("<th>").append(inline(cell)).append("</th>");
        }
        html.append("</tr></thead><tbody>");
        for (List<String> row : rows) {
            html.append("<tr>");
            for (int c = 0; c < header.size(); c++) {
                html.append("<td>").append(c < row.size() ? inline(row.get(c)) : "").append("</td>");
            }
            html.append("</tr>");
        }
        return html.append("</tbody></table></div>").toString();
    }

    private static void flushParagraph(List<String> blocks, List<String> paragraph) {
        if (paragraph.isEmpty()) {
            return;
        }
        List<String> rendered = new ArrayList<>();
        for (String line : paragraph) {
            rendered.add(inline(line));
        }
        blocks.add("<p>" + String.join("<br>", rendered) + "</p>");
        paragraph.clear();
    }

    private static String flushList(List<String> blocks, List<String> items, String tag) {
        if (!items.isEmpty()) {
            String name = tag == null ? "ul" : tag;
            blocks.add("<" + name + ">" + String.join("", items) + "</" + name + ">");
            items.clear();
        }
        return null;
    }

    private static void flushQuote(List<String> blocks, List<String> quote) {
        if (quote.isEmpty()) {
            return;
        }
        List<String> paragraphs = new ArrayList<>();
        List<String> current = new ArrayList<>();
        for (String line : quote) {
            if (line.isEmpty()) {
                if (!current.isEmpty()) {
                    paragraphs.add("<p>" + String.join("<br>", current) + "</p>");
                    current.clear();
                }
            } else {
                current.add(inline(line));
            }
        }
        if (!current.isEmpty()) {
            paragraphs.add("<p>" + String.join("<br>", current) + "</p>");
        }
        blocks.add("<blockquote>" + String.join("", paragraphs) + "</blockquote>");
        quote.clear();
    }

    static String inline(String value) {
        String escaped = escape(value);
        // Code spans first so their content is not formatted.
        List<String> codes = new ArrayList<>();
        Matcher code = INLINE_CODE.matcher(escaped);
        StringBuilder withPlaceholders = new StringBuilder();
        while (code.find()) {
            codes.add("<code>" + code.group(1) + "</code>");
            code.appendReplacement(withPlaceholders, "\u0000" + (codes.size() - 1) + "\u0000");
        }
        code.appendTail(withPlaceholders);
        String html = withPlaceholders.toString();
        html = links(html);
        html = bareUrls(html);
        html = BOLD.matcher(html).replaceAll("<strong>$1</strong>");
        html = STRIKE.matcher(html).replaceAll("<del>$1</del>");
        html = ITALIC.matcher(html).replaceAll("<em>$1</em>");
        for (int index = 0; index < codes.size(); index++) {
            html = html.replace("\u0000" + index + "\u0000", codes.get(index));
        }
        return html;
    }

    private static String links(String escaped) {
        Matcher matcher = MARKDOWN_LINK.matcher(escaped);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(anchor(matcher.group(2), matcher.group(1))));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String bareUrls(String html) {
        Matcher anchor = ANCHOR.matcher(html);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (anchor.find()) {
            out.append(linkUrls(html.substring(last, anchor.start())));
            out.append(anchor.group());
            last = anchor.end();
        }
        out.append(linkUrls(html.substring(last)));
        return out.toString();
    }

    private static String linkUrls(String text) {
        Matcher matcher = URL.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String url = trimTrailingPunctuation(matcher.group(1));
            String trailing = matcher.group(1).substring(url.length());
            matcher.appendReplacement(out, Matcher.quoteReplacement(anchor(url, url) + trailing));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String trimTrailingPunctuation(String url) {
        String value = url;
        while (!value.isEmpty() && ".,;:!?，。；：！？）)】」』".indexOf(value.charAt(value.length() - 1)) >= 0) {
            value = value.substring(0, value.length() - 1);
        }
        // A trailing "&gt;" is an escaped '>' from surrounding text such as <https://...>.
        while (value.endsWith("&gt;")) {
            value = value.substring(0, value.length() - 4);
        }
        return value;
    }

    /** Both arguments are already HTML-escaped. */
    private static String anchor(String escapedUrl, String escapedLabel) {
        return "<a href=\"" + escapedUrl + "\" target=\"_blank\" rel=\"noopener noreferrer nofollow\">" + escapedLabel + "</a>";
    }

    private static String[] lines(String markdown) {
        return markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
    }

    public static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                case '\u0000' -> out.append('�');
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
