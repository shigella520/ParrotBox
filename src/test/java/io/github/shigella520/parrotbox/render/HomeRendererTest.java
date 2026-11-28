package io.github.shigella520.parrotbox.render;

import io.github.shigella520.parrotbox.stats.StatsService;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HomeRendererTest {
    @Test
    void axisUsesCleanStepsAndAtMostFourIntervals() {
        assertThat(HomeRenderer.axis(0)).containsExactly(1, 1);
        assertThat(HomeRenderer.axis(3)).containsExactly(3, 3);
        assertThat(HomeRenderer.axis(7)).containsExactly(8, 4);
        assertThat(HomeRenderer.axis(9)).containsExactly(10, 2);
        assertThat(HomeRenderer.axis(37)).containsExactly(40, 4);
        assertThat(HomeRenderer.axis(41)).containsExactly(60, 3);
    }

    @Test
    void compactNumbersUseWanAboveTenThousand() {
        assertThat(HomeRenderer.compact(0)).isEqualTo("0");
        assertThat(HomeRenderer.compact(1284)).isEqualTo("1,284");
        assertThat(HomeRenderer.compact(12_900)).isEqualTo("1.2万");
        assertThat(HomeRenderer.compact(30_000)).isEqualTo("3万");
        assertThat(HomeRenderer.compact(250_000_000)).isEqualTo("2.5亿");
    }

    @Test
    void chartHasOneFocusableColumnPerDayAndATableView() {
        List<StatsService.DayCount> days = new ArrayList<>();
        LocalDate first = LocalDate.of(2026, 10, 30);
        for (int i = 0; i < 30; i++) {
            days.add(new StatsService.DayCount(first.plusDays(i), i == 29 ? 4 : (i == 10 ? 2 : 0)));
        }
        String html = HomeRenderer.chart(days);
        assertThat(html.split("class=\"chart-col", -1)).hasSize(31);
        // Zero days draw no bar; the tallest bar reaches the axis top (4 → 100%).
        assertThat(html.split("class=\"chart-bar ", -1)).hasSize(3);
        assertThat(html).contains("chart-bar h100").contains("chart-bar h50");
        assertThat(html).contains("aria-label=\"今天新建 4 个\"").contains("aria-label=\"11月9日新建 2 个\"");
        assertThat(html).contains("<details class=\"chart-table\">").contains("<td>2026-11-28</td><td>4</td>");
    }
}
