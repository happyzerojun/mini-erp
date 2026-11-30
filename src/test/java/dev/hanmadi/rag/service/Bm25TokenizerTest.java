package dev.hanmadi.rag.service;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class Bm25TokenizerTest {

    @Test
    void 한글은_2gram으로_쪼갠다() {
        assertEquals(List.of("인덱", "덱스"), Bm25Tokenizer.tokens("인덱스"));
    }

    @Test
    void 조사가_붙어도_어간_2gram을_공유한다() {
        assertTrue(Bm25Tokenizer.tokens("인덱스를").containsAll(Bm25Tokenizer.tokens("인덱스")));
    }

    @Test
    void 영문과_숫자는_소문자_단어로_둔다() {
        assertEquals(List.of("oracle", "ora", "00054"), Bm25Tokenizer.tokens("Oracle ORA-00054"));
    }
}
