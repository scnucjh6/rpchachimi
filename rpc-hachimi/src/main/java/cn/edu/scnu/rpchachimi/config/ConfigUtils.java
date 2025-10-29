package cn.edu.scnu.rpchachimi.config;

import cn.hutool.core.util.StrUtil;
import cn.hutool.setting.dialect.Props;
import cn.hutool.setting.yaml.YamlUtil;

import java.util.Map;
import java.util.Properties;

/**
 * 配置工具类
 */
public class ConfigUtils {

    /**
     * 加载配置对象
     *
     * @param tClass
     * @param prefix
     * @param <T>
     * @return
     */
    public static <T> T loadConfig(Class<T> tClass, String prefix) {
        return loadConfig(tClass, prefix, "");
    }

    /**
     * 加载配置对象，支持区分环境
     *
     * @param tClass
     * @param prefix
     * @param environment
     * @param <T>
     * @return
     */
    public static <T> T loadConfig(Class<T> tClass, String prefix, String environment) {
        StringBuilder configFileBuilder = new StringBuilder("application");
        if (StrUtil.isNotBlank(environment)) {
            configFileBuilder.append("-").append(environment);
        }
        configFileBuilder.append(".yml");
        
        // 尝试加载YML文件
        try {
            // 使用YamlUtil.loadByPath加载YAML文件
            Map<String, Object> yamlMap = YamlUtil.loadByPath(configFileBuilder.toString());
            // 将嵌套的Map结构扁平化为Properties可以处理的格式
            Properties properties = new Properties();
            flattenMapToProperties(yamlMap, properties, "");

            System.out.println("Loaded config from " + properties.toString());

            Props props = new Props();
            props.putAll(properties);
            return props.toBean(tClass, prefix);
        } catch (Exception e) {
            // YML文件加载失败，尝试加载properties文件
            configFileBuilder.replace(configFileBuilder.length() - 4, configFileBuilder.length(), ".properties");
            Props props = new Props(configFileBuilder.toString());
            return props.toBean(tClass, prefix);
        }
    }
    
    /**
     * 将嵌套的Map结构扁平化为Properties可以处理的格式
     * 例如: {"rpc": {"name": "hachimi-provider", "version": "2.0"}} 
     * 转换为: {"rpc.name": "hachimi-provider", "rpc.version": "2.0"}
     *
     * @param map 嵌套的Map结构
     * @param properties Properties对象
     * @param prefix 前缀
     */
    private static void flattenMapToProperties(Map<String, Object> map, Properties properties, String prefix) {
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();

            String fullKey = StrUtil.isBlank(prefix) ? key : prefix + "." + key;
            
            if (value instanceof Map) {
                // 如果值是Map，递归处理
                flattenMapToProperties((Map<String, Object>) value, properties, fullKey);
            } else {
                // 如果值不是Map，直接放入Properties
                properties.setProperty(fullKey, value.toString());
            }
        }
    }
}