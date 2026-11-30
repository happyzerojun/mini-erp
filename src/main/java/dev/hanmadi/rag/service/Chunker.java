package dev.hanmadi.rag.service;

import java.util.ArrayList;
import java.util.List;

/**
 * 마크다운 청커. 빈 줄로 나뉜 블록(문단, 표, 코드 펜스)을 size 글자까지 이어 붙인다.
 * 블록이 size 보다 크면 줄 단위로, 줄이 size 보다 크면 글자 수로 자른다.
 * 겹침(overlap)은 두지 않는다. 각 청크는 첫 블록의 제목 경로를 가진다.
 */
public final class Chunker {

    public record Chunk(int ordinal, String heading, String body) {}

    private record Block(String heading, String text) {}

    private Chunker() {}

    public static List<Chunk> chunk(String markdown, int size) {
        List<Block> blocks = toBlocks(markdown, size);
        List<Chunk> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        String curHeading = "";
        boolean curHasHeadingBlock = false;
        for (Block b : blocks) {
            boolean startsSection = b.text.startsWith("#");
            boolean wouldOverflow = cur.length() > 0 && cur.length() + 2 + b.text.length() > size;
            boolean sectionBreak = startsSection && cur.length() >= size / 2;
            if (cur.length() > 0 && (wouldOverflow || sectionBreak)) {
                out.add(new Chunk(out.size(), curHeading, cur.toString()));
                cur.setLength(0);
            }
            if (cur.length() == 0) curHeading = b.heading;
            else cur.append("\n\n");
            cur.append(b.text);
        }
        if (cur.length() > 0) out.add(new Chunk(out.size(), curHeading, cur.toString()));
        return out;
    }

    private static List<Block> toBlocks(String md, int size) {
        List<Block> blocks = new ArrayList<>();
        String[] lines = md.replace("\r\n", "\n").split("\n", -1);
        List<String> path = new ArrayList<>();
        StringBuilder blk = new StringBuilder();
        boolean inFence = false;
        String blkHeading = "";
        for (String line : lines) {
            String t = line.stripTrailing();
            if (t.startsWith("```")) inFence = !inFence;
            if (!inFence && t.isBlank()) {
                flush(blocks, blk, blkHeading, size);
                continue;
            }
            if (!inFence && t.startsWith("#")) {
                int lvl = 0;
                while (lvl < t.length() && t.charAt(lvl) == '#') lvl++;
                if (lvl <= 6 && lvl < t.length() && t.charAt(lvl) == ' ') {
                    flush(blocks, blk, blkHeading, size);
                    while (path.size() >= lvl) path.remove(path.size() - 1);
                    while (path.size() < lvl - 1) path.add("");
                    path.add(t.substring(lvl + 1).trim());
                    blkHeading = String.join(" > ", path.stream().filter(x -> !x.isEmpty()).toList());
                    blocks.add(new Block(blkHeading, t));
                    continue;
                }
            }
            if (blk.length() == 0) blkHeading = String.join(" > ", path.stream().filter(x -> !x.isEmpty()).toList());
            if (blk.length() > 0) blk.append('\n');
            blk.append(t);
        }
        flush(blocks, blk, blkHeading, size);
        return blocks;
    }

    private static void flush(List<Block> blocks, StringBuilder blk, String heading, int size) {
        if (blk.length() == 0) return;
        String text = blk.toString();
        blk.setLength(0);
        if (text.length() <= size) {
            blocks.add(new Block(heading, text));
            return;
        }
        StringBuilder piece = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            while (line.length() > size) {
                if (piece.length() > 0) { blocks.add(new Block(heading, piece.toString())); piece.setLength(0); }
                blocks.add(new Block(heading, line.substring(0, size)));
                line = line.substring(size);
            }
            if (piece.length() > 0 && piece.length() + 1 + line.length() > size) {
                blocks.add(new Block(heading, piece.toString()));
                piece.setLength(0);
            }
            if (piece.length() > 0) piece.append('\n');
            piece.append(line);
        }
        if (piece.length() > 0) blocks.add(new Block(heading, piece.toString()));
    }
}
