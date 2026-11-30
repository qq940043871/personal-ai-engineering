package com.openclaw.harness.provider;

/**
 * Token 使用统计（Python 版 harness/provider/base.py 的 Usage）。
 */
public class Usage {

    private int inputTokens;
    private int outputTokens;

    public Usage() {
    }

    public Usage(int inputTokens, int outputTokens) {
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
    }

    public int getInputTokens() {
        return inputTokens;
    }

    public void setInputTokens(int inputTokens) {
        this.inputTokens = inputTokens;
    }

    public int getOutputTokens() {
        return outputTokens;
    }

    public void setOutputTokens(int outputTokens) {
        this.outputTokens = outputTokens;
    }

    public int getTotalTokens() {
        return inputTokens + outputTokens;
    }

    @Override
    public String toString() {
        return "Usage{input=" + inputTokens + ", output=" + outputTokens + "}";
    }
}
