package com.dolphin.ticket.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 提示词加载器:从 {@code classpath:prompts/<id>/<version>.st} 读取并缓存。
 *
 * <p>版本来源:
 * <ol>
 *   <li>{@code dolphin.prompts.active.<id>} 配置覆盖(支持环境变量);</li>
 *   <li>未配置时取 {@code prompts/manifest.yml} 的 active 版本;</li>
 *   <li>两者都没有时回退 v1。</li>
 * </ol>
 *
 * <p>启动时校验每个活跃版本的文件存在,配置写错快速失败——不会出现"以为在跑 v2,
 * 实际加载了旧文件"的静默漂移。版本信息写入启动日志,便于面试/排障时确认当前口径。
 *
 * <p>不用 Spring AI 的 PromptTemplate 渲染,避免 .st 文件里的字面大括号被模板引擎吃掉;
 * 变量注入统一由 Agent 代码做字符串拼接。
 */
@Component
public class PromptLoader {

    private static final Logger log = LoggerFactory.getLogger(PromptLoader.class);
    private static final String DEFAULT_VERSION = "v1";
    private static final String MANIFEST = "prompts/manifest.yml";

    private final PromptProperties properties;
    private final Map<String, PromptMeta> manifest;
    private final ConcurrentHashMap<String, String> cache = new ConcurrentHashMap<>();

    public PromptLoader(PromptProperties properties) {
        this.properties = properties;
        this.manifest = loadManifest();
        validateAndLog();
    }

    /** 加载提示词;name 兼容旧写法 "triage.st" 与 "triage" */
    public String load(String name) {
        String id = idOf(name);
        String version = activeVersion(id);
        String path = "prompts/" + id + "/" + version + ".st";
        return cache.computeIfAbsent(path, k -> read(k));
    }

    /** 某个 Prompt 当前生效的版本 */
    public String activeVersion(String id) {
        String configured = properties.getActive().get(id);
        if (configured != null && !configured.isBlank()) {
            return configured.trim();
        }
        PromptMeta meta = manifest.get(id);
        return meta == null ? DEFAULT_VERSION : meta.activeVersion();
    }

    /** 清单快照(id → 元数据),供文档/诊断/契约测试使用 */
    public Map<String, PromptMeta> manifest() {
        return Collections.unmodifiableMap(manifest);
    }

    /** 当前生效版本快照(id → version) */
    public Map<String, String> activeVersions() {
        Set<String> ids = new LinkedHashSet<>(manifest.keySet());
        ids.addAll(properties.getActive().keySet());
        Map<String, String> versions = new LinkedHashMap<>();
        for (String id : ids) {
            versions.put(id, activeVersion(id));
        }
        return Collections.unmodifiableMap(versions);
    }

    private void validateAndLog() {
        Map<String, String> versions = activeVersions();
        for (Map.Entry<String, String> entry : versions.entrySet()) {
            String path = "prompts/" + entry.getKey() + "/" + entry.getValue() + ".st";
            if (!new ClassPathResource(path).exists()) {
                throw new IllegalStateException("Prompt 活跃版本文件不存在: " + path
                        + "(检查 dolphin.prompts.active." + entry.getKey() + " 或 manifest.yml)");
            }
            log.info("[prompt] active {}={} source={}", entry.getKey(), entry.getValue(), path);
        }
        log.info("[prompt] 活跃版本: {}", versions);
    }

    private Map<String, PromptMeta> loadManifest() {
        ClassPathResource resource = new ClassPathResource(MANIFEST);
        if (!resource.exists()) {
            log.warn("[prompt] 未找到 {},所有 Prompt 按 v1 加载", MANIFEST);
            return Map.of();
        }
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(resource);
        Properties props = yaml.getObject();
        if (props == null) {
            return Map.of();
        }
        Map<String, Map<String, String>> grouped = new LinkedHashMap<>();
        for (String key : props.stringPropertyNames()) {
            int dot = key.lastIndexOf('.');
            if (dot <= 0) {
                continue;
            }
            String id = key.substring(0, dot);
            String field = key.substring(dot + 1);
            grouped.computeIfAbsent(id, k -> new LinkedHashMap<>()).put(field, props.getProperty(key));
        }
        Map<String, PromptMeta> metas = new LinkedHashMap<>();
        grouped.forEach((id, fields) -> metas.put(id, new PromptMeta(id,
                fields.getOrDefault("active", DEFAULT_VERSION),
                fields.get("owner"), fields.get("updated"), fields.get("changelog"))));
        return metas;
    }

    private static String read(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("加载提示词失败: " + path, e);
        }
    }

    private static String idOf(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("提示词名称不能为空");
        }
        String id = name.trim();
        return id.endsWith(".st") ? id.substring(0, id.length() - 3) : id;
    }

    /** 单条 Prompt 元数据(manifest.yml) */
    public record PromptMeta(String id, String activeVersion, String owner, String updated,
                             String changelog) {
    }
}
