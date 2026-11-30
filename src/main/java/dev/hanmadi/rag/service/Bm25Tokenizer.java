package dev.hanmadi.rag.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 형태소 분석기 없이 쓰는 토크나이저.
 * 한글 연속 구간은 글자 2-gram, 영문/숫자 구간은 소문자 단어 그대로.
 * "인덱스를" 과 "인덱스" 가 같은 2-gram("인덱","덱스")을 공유하게 하는 것이 목적이다.
 */
public final class Bm25Tokenizer {

    private Bm25Tokenizer() {}

    public static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        String s = text.toLowerCase();
        int n = s.length();
        int i = 0;
        while (i < n) {
            int cp = s.codePointAt(i);
            if (isHangul(cp)) {
                int j = i;
                while (j < n && isHangul(s.codePointAt(j))) j += Character.charCount(s.codePointAt(j));
                String run = s.substring(i, j);
                int[] cps = run.codePoints().toArray();
                for (int k = 0; k + 1 < cps.length; k++) {
                    out.add(new String(cps, k, 2));
                }
                i = j;
            } else if (Character.isLetterOrDigit(cp)) {
                int j = i;
                while (j < n && Character.isLetterOrDigit(s.codePointAt(j)) && !isHangul(s.codePointAt(j))) {
                    j += Character.charCount(s.codePointAt(j));
                }
                String w = s.substring(i, j);
                if (w.length() >= 2 || Character.isDigit(w.codePointAt(0))) out.add(w);
                i = j;
            } else {
                i += Character.charCount(cp);
            }
        }
        return out;
    }

    /** 토큰별 빈도. 삽입 순서를 유지한다. */
    public static Map<String, Integer> termFreq(String text) {
        Map<String, Integer> tf = new LinkedHashMap<>();
        for (String t : tokens(text)) tf.merge(t, 1, Integer::sum);
        return tf;
    }

    private static boolean isHangul(int cp) {
        return (cp >= 0xAC00 && cp <= 0xD7A3) || (cp >= 0x3131 && cp <= 0x318E);
    }
}
