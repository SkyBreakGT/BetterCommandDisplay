package com.bcd.llmaddon.provider;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// 动态路由与降级（v7.0 §2.1.2）。
// 按 priority 依次尝试各节点；某个节点超时 / 429 / 5xx 后进入冷却期，
// 冷却期内后续请求直接跳过它，避免每次都先撞一遍墙。
// 全部节点失败时抛最后一个异常，由调用方决定是否静默回退到本地正则/拼音搜索。
public final class ChatRouter {

    // 失败节点的冷却时长：限流类错误通常需要更久，这里统一 60 秒，足够避开一波 429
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

    // 当前可尝试的节点：跳过冷却中的；如果全在冷却，退化为全部尝试，
    // 否则冷却期内的请求会直接失败——宁可再撞一次也不能让功能整段不可用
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
                // 适配器自身的意外异常（空指针、JSON 结构异常）视为该节点失败。
                // 只捕获 RuntimeException：Error（OOM / StackOverflow）必须向上抛，
                // 继续尝试下一个节点只会让问题更严重
                last = ProviderException.network("节点异常：" + t.getClass().getSimpleName(), t);
                cooldownUntil.put(p.id(), System.currentTimeMillis() + COOLDOWN_MS);
            }
        }
        throw last == null ? new ProviderException("所有节点均失败", -4, false, null) : last;
    }

    // 供诊断页展示：节点顺序与冷却状态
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
