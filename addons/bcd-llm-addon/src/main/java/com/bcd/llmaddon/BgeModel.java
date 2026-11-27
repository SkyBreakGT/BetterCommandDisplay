package com.bcd.llmaddon;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

// BGE-small-zh-v1.5 ONNX 推理封装。
// 输入 input_ids + attention_mask，输出 last_hidden_state，取 [CLS]（位置 0）的向量作为句向量。
// 模型文件（INT8 量化）与 vocab.txt 放在 config/bettercommanddisplay/llm/ 下。
public final class BgeModel {
    private static final int MAX_LEN = 512;

    private final OrtEnvironment env;
    private final OrtSession session;

    public BgeModel(String modelPath) throws OrtException {
        env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        // 限制推理线程：小模型单条推理几毫秒，没必要占满全部核心，
        // 否则重建几千条向量时会短时把 CPU 打满、拖累游戏帧率
        opts.setIntraOpNumThreads(2);
        opts.setInterOpNumThreads(1);
        session = env.createSession(modelPath, opts);
    }

    // 对一段文本编码，返回 512 维 float 向量（bge-small-zh-v1.5 的 hidden_size）
    public float[] encode(BertTokenizer tokenizer, String text) throws OrtException {
        int[] ids = tokenizer.encode(text);
        int seqLen = ids.length;
        long[] inputIds = new long[seqLen];
        long[] attnMask = new long[seqLen];
        for (int i = 0; i < seqLen; i++) {
            inputIds[i] = ids[i];
            attnMask[i] = 1L;
        }
        long[] shape = {1, seqLen};
        long[] typeIds = new long[seqLen];

        // 有些导出的模型需要 token_type_ids，有些不需要；先带上，被拒则去掉重试
        OnnxTensor idsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(inputIds), shape);
        OnnxTensor maskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(attnMask), shape);
        OnnxTensor typeTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(typeIds), shape);
        try {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put("input_ids", idsTensor);
            inputs.put("attention_mask", maskTensor);
            inputs.put("token_type_ids", typeTensor);

            float[][][] hidden;
            try {
                hidden = runModel(inputs);
            } catch (OrtException e) {
                inputs.remove("token_type_ids");
                hidden = runModel(inputs);
            }
            // 取 [CLS]（位置 0）的向量作为句向量
            return normalize(hidden[0][0]);
        } finally {
            idsTensor.close();
            maskTensor.close();
            typeTensor.close();
        }
    }

    private float[][][] runModel(Map<String, OnnxTensor> inputs) throws OrtException {
        try (OrtSession.Result result = session.run(inputs)) {
            // 输出名通常是 last_hidden_state；result.get(0) 取第一个输出
            return (float[][][]) result.get(0).getValue();
        }
    }

    // L2 归一化：BGE 模型输出后通常做归一化再算余弦相似度
    private static float[] normalize(float[] v) {
        float sum = 0;
        for (float x : v) {
            sum += x * x;
        }
        float norm = (float) Math.sqrt(sum);
        if (norm == 0) {
            return v;
        }
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) {
            out[i] = v[i] / norm;
        }
        return out;
    }

    public void close() {
        try {
            session.close();
        } catch (OrtException ignored) {
        }
    }
}
