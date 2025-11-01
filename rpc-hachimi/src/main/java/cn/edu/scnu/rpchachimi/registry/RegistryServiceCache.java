package cn.edu.scnu.rpchachimi.registry;



import cn.edu.scnu.rpchachimi.model.ServiceMetaInfo;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 注册中心服务本地缓存
 */
public class RegistryServiceCache {

    /**
     * 服务缓存
     */
    Map<String, List<ServiceMetaInfo>> serviceCache = new HashMap<>();

    /**
     * 写缓存
     *
     * @param
     * @return
     */
    void writeCache(String serviceNodeKey, List<ServiceMetaInfo> newServiceCache) {
        this.serviceCache.put(serviceNodeKey, newServiceCache);
    }

    /**
     * 读缓存
     *
     * @return
     */
    List<ServiceMetaInfo> readCache(String serviceNodeKey) {
        return this.serviceCache.get(serviceNodeKey);
    }

    /**
     * 清空缓存
     */
    void clearCache(String serviceNodeKey) {
        this.serviceCache.remove(serviceNodeKey);
    }
}
