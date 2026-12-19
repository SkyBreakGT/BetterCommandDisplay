package com.bcd.llmaddon.provider;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class ChatRouter {

    private static final long COOLDOWN_MS = 60_000L;

    private final List<ChatProvider> chain;
    private final Map<String, Long> cooldownUntil = new ConcurrentHashMap<>();

    public ChatRouter(List<ChatProvider> chain) {
        this.chain = List.copyOf(chain);
    }

    public boolean available() {
        return !chain.isEmpty();
    }

    public int size() {
        return chain.size();
    }

    private List<ChatProvider> candidates() {
        long now = System.currentTimeMillis();
        List<ChatProvider> ok = new ArrayList<>(chain.size());
        for (ChatProvider p : chain) {
            Long until = cooldownUntil.get(p.id());
            if (until == null || until <= now) {
                ok.add(p);
            }
        }
        return ok.isEmpty() ? chain : ok;
    }

    public ChatProvider.Response chat(List<ChatProvider.Message> messages, ChatProvider.Options options)
            throws ProviderException {
        if (chain.isEmpty()) {
            throw new ProviderException("没有可用的 AI 节点", -4, false, null);
        }
        ProviderException last = null;
        for (ChatProvider p : candidates()) {
            try {
                ChatProvider.Response r = p.chat(messages, options);
                cooldownUntil.remove(p.id());
                return r;
            } catch (ProviderException e) {
                last = e;
                if (e.retryable()) {
                    cooldownUntil.put(p.id(), System.currentTimeMillis() + COOLDOWN_MS);
                }
            } catch (RuntimeException t) {
                last = ProviderException.network("节点异常：" + t.getClass().getSimpleName(), t);
                cooldownUntil.put(p.id(), System.currentTimeMillis() + COOLDOWN_MS);
            }
        }
        throw last == null ? new ProviderException("所有节点均失败", -4, false, null) : last;
    }

    public String describe() {
        long now = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        for (ChatProvider p : chain) {
            if (sb.length() > 0) {
                sb.append(" → ");
            }
            sb.append(p.id()).append('(').append(p.model()).append(')');
            Long until = cooldownUntil.get(p.id());
            if (until != null && until > now) {
                sb.append("[冷却 ").append((until - now) / 1000).append("s]");
            }
        }
        return sb.toString();
    }
}
