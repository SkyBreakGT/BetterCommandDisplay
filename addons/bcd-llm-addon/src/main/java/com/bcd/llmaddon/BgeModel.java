package com.bcd.llmaddon;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

public final class BgeModel {
    private static final int MAX_LEN = 512;

    private final OrtEnvironment env;
    private final OrtSession session;

    public BgeModel(String modelPath) throws OrtException {
        env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        opts.setIntraOpNumThreads(2);
        opts.setInterOpNumThreads(1);
        session = env.createSession(modelPath, opts);
    }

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
            return normalize(hidden[0][0]);
        } finally {
            idsTensor.close();
            maskTensor.close();
            typeTensor.close();
        }
    }

    private float[][][] runModel(Map<String, OnnxTensor> inputs) throws OrtException {
        try (OrtSession.Result result = session.run(inputs)) {
            return (float[][][]) result.get(0).getValue();
        }
    }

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
