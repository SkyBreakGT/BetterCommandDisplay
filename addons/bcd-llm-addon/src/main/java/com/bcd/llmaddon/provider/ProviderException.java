package com.bcd.llmaddon.provider;

// 推理调用失败。retryable 决定路由层是否继续尝试下一个节点：
// 429 限流、5xx、超时、连接异常属于可重试；401/403/400 通常是 key 或请求问题，
// 但因为每个节点的 key 不同，仍然值得切换，所以统一按可重试处理，只保留状态码用于日志。
public class ProviderException extends Exception {

    private final int statusCode;
    private final boolean retryable;

    public ProviderException(String message, int statusCode, boolean retryable, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
        this.retryable = retryable;
    }

    public int statusCode() {
        return statusCode;
    }

    public boolean retryable() {
        return retryable;
    }

    public static ProviderException network(String message, Throwable cause) {
        return new ProviderException(message, -1, true, cause);
    }

    public static ProviderException timeout(String message) {
        return new ProviderException(message, -2, true, null);
    }

    // HTTP 错误：响应体可能含敏感信息，只截取前 300 字符用于日志
    public static ProviderException http(int code, String body) {
        String detail = body == null ? "" : body.strip();
        if (detail.length() > 300) {
            detail = detail.substring(0, 300) + "…";
        }
        // 429 与 5xx 明确可重试；408 超时同样可重试
        boolean retryable = code == 408 || code == 429 || code >= 500;
        return new ProviderException("HTTP " + code + (detail.isEmpty() ? "" : "：" + detail),
                code, retryable, null);
    }

    // 响应能解析但内容为空，属于可重试（换个节点可能正常）
    public static ProviderException empty(String message) {
        return new ProviderException(message, -3, true, null);
    }
}
