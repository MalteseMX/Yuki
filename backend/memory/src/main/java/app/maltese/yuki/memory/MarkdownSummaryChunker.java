package app.maltese.yuki.memory;

import app.maltese.yuki.common.crypto.TokenEstimator;
import app.maltese.yuki.domain.memory.NewEpochSummaryChunk;
import app.maltese.yuki.domain.memory.SummaryChunker;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Deterministic Markdown heading-aware chunker splitting L3 Epoch Summaries into
 * searchable {@link NewEpochSummaryChunk} blocks with hierarchical {@code headingPath}.
 */
public final class MarkdownSummaryChunker implements SummaryChunker {

    private static final int MAX_CHUNK_CHARS = 1_800;

    @Override
    public List<NewEpochSummaryChunk> chunk(String summaryMarkdown, String lang) {
        if (summaryMarkdown == null || summaryMarkdown.isBlank()) {
            return List.of();
        }
        String effectiveLang = (lang == null || lang.isBlank()) ? "zh" : lang.trim();
        String[] lines = summaryMarkdown.replace("\r\n", "\n").split("\n");

        List<NewEpochSummaryChunk> result = new ArrayList<>();
        Deque<Heading> headings = new ArrayDeque<>();
        StringBuilder current = new StringBuilder();

        for (String line : lines) {
            int level = headingLevel(line);
            if (level > 0) {
                flush(result, headings, current, effectiveLang);
                String title = line.substring(level).trim();
                while (!headings.isEmpty() && headings.peekLast().level >= level) {
                    headings.removeLast();
                }
                headings.addLast(new Heading(level, title));
                current.append(line).append('\n');
            } else {
                if (current.length() + line.length() > MAX_CHUNK_CHARS && !current.isEmpty()) {
                    flush(result, headings, current, effectiveLang);
                }
                current.append(line).append('\n');
            }
        }
        flush(result, headings, current, effectiveLang);
        return List.copyOf(result);
    }

    private static void flush(
            List<NewEpochSummaryChunk> out,
            Deque<Heading> headings,
            StringBuilder buffer,
            String lang) {
        String md = buffer.toString().trim();
        buffer.setLength(0);
        if (md.isEmpty()) {
            return;
        }
        String plain = md.replaceAll("(?m)^#{1,6}\\s*", "")
                .replaceAll("[`*_~]", "")
                .trim();
        String path = headings.stream().map(h -> h.title).reduce((a, b) -> a + " > " + b).orElse("Summary");
        out.add(new NewEpochSummaryChunk(
                out.size(),
                path,
                md,
                plain,
                Math.max(1, TokenEstimator.estimateText(plain)),
                lang));
    }

    private static int headingLevel(String line) {
        int i = 0;
        while (i < line.length() && i < 6 && line.charAt(i) == '#') {
            i++;
        }
        if (i > 0 && i < line.length() && line.charAt(i) == ' ') {
            return i;
        }
        return 0;
    }

    private record Heading(int level, String title) {
    }
}
