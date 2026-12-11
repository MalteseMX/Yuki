package app.maltese.yuki.domain.memory;

import java.util.List;

@FunctionalInterface
public interface SummaryChunker {

    List<NewEpochSummaryChunk> chunk(String summaryMarkdown, String lang);
}
