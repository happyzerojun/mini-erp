package dev.hanmadi.rag.service;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import dev.hanmadi.rag.config.RagProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.nio.LongBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** ONNX Runtime 으로 다국어 임베딩 모델을 프로세스 안에서 직접 돌린다. 평균 풀링 후 L2 정규화. */
@Service
public class EmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingService.class);

    private final RagProperties props;
    private OrtEnvironment env;
    private OrtSession session;
    private HuggingFaceTokenizer tokenizer;
    private Set<String> inputNames;

    public EmbeddingService(RagProperties props) {
        this.props = props;
    }

    @PostConstruct
    void load() throws Exception {
        long t0 = System.nanoTime();
        Path dir = Path.of(props.embedding().modelDir());
        tokenizer = HuggingFaceTokenizer.builder()
                .optTokenizerPath(dir.resolve("tokenizer.json"))
                .optTruncation(true)
                .optMaxLength(props.embedding().maxTokens())
                .optPadding(false)
                .build();
        env = OrtEnvironment.getEnvironment();
        session = env.createSession(dir.resolve("onnx/model.onnx").toString(), new OrtSession.SessionOptions());
        inputNames = session.getInputNames();
        log.info("임베딩 모델 로드: name={} dim={} inputs={} {}ms", props.embedding().name(),
                props.embedding().dim(), inputNames, (System.nanoTime() - t0) / 1_000_000);
    }

    @PreDestroy
    void close() throws OrtException {
        if (session != null) session.close();
    }

    public String modelName() { return props.embedding().name(); }
    public int dim() { return props.embedding().dim(); }

    public float[] embedQuery(String text) {
        return embed(List.of(props.embedding().queryPrefix() + text)).get(0);
    }

    public List<float[]> embedPassages(List<String> texts) {
        List<String> prefixed = texts.stream().map(t -> props.embedding().passagePrefix() + t).toList();
        // 길이가 비슷한 것끼리 배치를 묶어 패딩 낭비를 줄인다.
        Integer[] order = new Integer[prefixed.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, Comparator.comparingInt(i -> prefixed.get(i).length()));
        float[][] res = new float[prefixed.size()][];
        int bs = props.embedding().batchSize();
        for (int s = 0; s < order.length; s += bs) {
            int e = Math.min(order.length, s + bs);
            List<String> batch = new ArrayList<>();
            for (int i = s; i < e; i++) batch.add(prefixed.get(order[i]));
            List<float[]> v = embed(batch);
            for (int i = s; i < e; i++) res[order[i]] = v.get(i - s);
        }
        return List.of(res);
    }

    private synchronized List<float[]> embed(List<String> texts) {
        try {
            Encoding[] enc = tokenizer.batchEncode(texts.toArray(new String[0]));
            int b = enc.length;
            int len = 0;
            for (Encoding e : enc) len = Math.max(len, e.getIds().length);
            long[] ids = new long[b * len];
            long[] mask = new long[b * len];
            for (int i = 0; i < b; i++) {
                long[] x = enc[i].getIds();
                for (int j = 0; j < x.length; j++) { ids[i * len + j] = x[j]; mask[i * len + j] = 1; }
            }
            Map<String, OnnxTensor> in = new HashMap<>();
            long[] shape = {b, len};
            in.put("input_ids", OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape));
            in.put("attention_mask", OnnxTensor.createTensor(env, LongBuffer.wrap(mask), shape));
            if (inputNames.contains("token_type_ids")) {
                in.put("token_type_ids", OnnxTensor.createTensor(env, LongBuffer.wrap(new long[b * len]), shape));
            }
            try (OrtSession.Result r = session.run(in)) {
                float[][][] hs = (float[][][]) r.get(0).getValue();
                List<float[]> out = new ArrayList<>();
                for (int i = 0; i < b; i++) {
                    int d = hs[i][0].length;
                    float[] v = new float[d];
                    float cnt = 0;
                    for (int j = 0; j < len; j++) {
                        if (mask[i * len + j] == 0) continue;
                        cnt++;
                        for (int k = 0; k < d; k++) v[k] += hs[i][j][k];
                    }
                    double norm = 0;
                    for (int k = 0; k < d; k++) { v[k] /= cnt; norm += v[k] * v[k]; }
                    norm = Math.sqrt(norm);
                    for (int k = 0; k < d; k++) v[k] /= (float) norm;
                    out.add(v);
                }
                return out;
            } finally {
                in.values().forEach(OnnxTensor::close);
            }
        } catch (OrtException e) {
            throw new IllegalStateException("임베딩 실행 실패", e);
        }
    }
}
