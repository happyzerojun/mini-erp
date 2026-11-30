package dev.hanmadi.rag.service;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class ChunkerTest {

    private static final String DOC = """
            # 제목

            첫 문단이다. 락 대기 시간을 잰다.

            ## 결과

            | 방식 | 결과 |
            |---|---|
            | NOWAIT | 0.00초에 실패 |

            ```sql
            SELECT 1;

            SELECT 2;
            ```
            """;

    @Test
    void 청크는_크기를_넘지_않고_순번이_이어진다() {
        List<Chunker.Chunk> cs = Chunker.chunk(DOC, 60);
        for (int i = 0; i < cs.size(); i++) {
            assertEquals(i, cs.get(i).ordinal());
            assertTrue(cs.get(i).body().length() <= 60 + 2 + 60, "너무 긴 청크: " + cs.get(i).body());
        }
        assertTrue(cs.size() >= 2);
    }

    @Test
    void 코드_펜스_안의_빈_줄에서_자르지_않는다() {
        List<Chunker.Chunk> cs = Chunker.chunk(DOC, 400);
        assertTrue(cs.stream().anyMatch(c -> c.body().contains("SELECT 1;\n\nSELECT 2;")));
    }

    @Test
    void 같은_입력이면_같은_청크가_나온다() {
        assertEquals(Chunker.chunk(DOC, 100), Chunker.chunk(DOC, 100));
    }

    @Test
    void 제목_경로를_가진다() {
        List<Chunker.Chunk> cs = Chunker.chunk(DOC, 50);
        assertTrue(cs.stream().anyMatch(c -> c.heading().equals("제목 > 결과")));
    }
}
