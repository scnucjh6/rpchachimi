package cn.edu.scnu.rpchachimi.registry;

import cn.edu.scnu.rpchachimi.config.RegistryConfig;
import cn.edu.scnu.rpchachimi.model.ServiceMetaInfo;

import cn.hutool.core.collection.ConcurrentHashSet;
import cn.hutool.cron.CronUtil;
import cn.hutool.cron.task.Task;
import cn.hutool.json.JSONUtil;
import io.etcd.jetcd.*;
import io.etcd.jetcd.options.GetOption;
import io.etcd.jetcd.options.PutOption;
import io.etcd.jetcd.watch.WatchEvent;
import io.grpc.StatusRuntimeException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

public class EtcdRegistry implements Registry {

    private Client client;
    private KV kvClient;
    private Lease leaseClient;

    private final Map<String, ServiceMetaInfo> localRegisterNodeKeyMap = new HashMap<>();
    private final ConcurrentHashMap<String, Long> serviceLeaseMap = new ConcurrentHashMap<>();

    private static final String ETCD_ROOT_PATH = "/rpc/";
    private static final long TTL = 30L;
    private static final long HEARTBEAT_INTERVAL = 10L;

    /**
     * 注册中心服务缓存
     */
    private final RegistryServiceCache registryServiceCache = new RegistryServiceCache();

    /**
     * 正在监听的 key 集合
     */
    private final Set<String> watchingKeySet = new ConcurrentHashSet<>();

    /**
     * 公用租约ID
     */
    private long leaseId = -1;

    private RegistryConfig registryConfig;


    @Override
    public void init(RegistryConfig registryConfig) {
        this.registryConfig = registryConfig;
        client = Client.builder()
                .endpoints(registryConfig.getAddress())
                .connectTimeout(Duration.ofMillis(registryConfig.getTimeout()))
                .keepaliveTime(Duration.ofSeconds(30))
                .keepaliveTimeout(Duration.ofSeconds(10))
                .keepaliveWithoutCalls(true)
                .build();

        kvClient = client.getKVClient();
        leaseClient = client.getLeaseClient();

        heartBeat();

        Runtime.getRuntime().addShutdownHook(new Thread(this::destroy));
    }

    @Override
    public void register(ServiceMetaInfo serviceMetaInfo) throws Exception {

        String registerKey = serviceMetaInfo.getServiceNodeKey();

        if (!registerKey.startsWith(ETCD_ROOT_PATH))
            registerKey = ETCD_ROOT_PATH + registerKey;

        // 如果已注册，先清理旧租约
        if (serviceLeaseMap.containsKey(registerKey)) {
            try {
                serviceLeaseMap.remove(registerKey);
            } catch (Exception e) {
                System.err.println("撤销旧租约失败: " + registerKey + ", 错误: " + e.getMessage());
            }
        }

        if (leaseId == -1) {
            leaseId = leaseClient.grant(TTL).get(5, TimeUnit.SECONDS).getID();
        }

        ByteSequence key = ByteSequence.from(registerKey, StandardCharsets.UTF_8);
        ByteSequence value = ByteSequence.from(JSONUtil.toJsonStr(serviceMetaInfo), StandardCharsets.UTF_8);

        PutOption putOption = PutOption.builder().withLeaseId(leaseId).build();

        // 增加重试机制
        int maxRetries = 3;
        for (int i = 0; i < maxRetries; i++) {
            try {
                kvClient.put(key, value, putOption).get(5, TimeUnit.SECONDS);
                break; // 成功则跳出循环
            } catch (Exception e) {
                if (i == maxRetries - 1) {
                    throw e; // 最后一次重试仍然失败，抛出异常
                }
                System.err.println("注册服务失败，正在进行第 " + (i+1) + " 次重试: " + registerKey);
                Thread.sleep(1000); // 等待1秒后重试
            }
        }

        // 更新本地缓存
        localRegisterNodeKeyMap.put(registerKey, serviceMetaInfo);
        serviceLeaseMap.put(registerKey, leaseId);

        System.out.println("服务注册成功: " + registerKey + ", 租约ID: " + leaseId);
    }

    @Override
    public void unRegister(ServiceMetaInfo serviceMetaInfo) {
        String registerKey = ETCD_ROOT_PATH + serviceMetaInfo.getServiceNodeKey();
        unRegister(registerKey);
    }

    public void unRegister(String registerKey) {

        try {
            // 撤销租约并删除key
//            if (serviceLeaseMap.containsKey(registerKey)) {
//                Long leaseId = serviceLeaseMap.get(registerKey);
//                // 增加重试机制
//                int maxRetries = 3;
//                for (int i = 0; i < maxRetries; i++) {
//                    try {
//                        leaseClient.revoke(leaseId).get(5, TimeUnit.SECONDS);
//                        System.out.println("服务注销成功: " + registerKey + ", 租约ID: " + leaseId);
//                        break;
//                    } catch (Exception e) {
//                        if (i == maxRetries - 1) {
//                            throw e; // 最后一次重试仍然失败，抛出异常
//                        }
//                        System.err.println("注销服务失败，正在进行第 " + (i+1) + " 次重试: " + registerKey);
//                        Thread.sleep(1000); // 等待1秒后重试
//                    }
//                }
//            } else {
//                // 如果没有租约信息，直接删除key
//                kvClient.delete(ByteSequence.from(registerKey, StandardCharsets.UTF_8)).get(5, TimeUnit.SECONDS);
//                System.out.println("服务key删除成功: " + registerKey);
//            }
            kvClient.delete(ByteSequence.from(registerKey, StandardCharsets.UTF_8)).get(5, TimeUnit.SECONDS);
            System.out.println("服务key删除成功: " + registerKey);
        } catch (Exception e) {
            System.err.println("注销服务失败: " + registerKey);
            e.printStackTrace();
        }
    }


    public List<ServiceMetaInfo> serviceDiscovery(String serviceKey) {
        // 优先从缓存获取服务
        List<ServiceMetaInfo> cachedServiceMetaInfoList = registryServiceCache.readCache(serviceKey);
        if (cachedServiceMetaInfoList != null) {
            return cachedServiceMetaInfoList;
        }

        // 前缀搜索，结尾一定要加 '/'
        String searchPrefix = ETCD_ROOT_PATH + serviceKey + "/";

        try {
            // 前缀查询
            GetOption getOption = GetOption.builder().isPrefix(true).build();
            List<KeyValue> keyValues = kvClient.get(
                            ByteSequence.from(searchPrefix, StandardCharsets.UTF_8),
                            getOption)
                    .get()
                    .getKvs();
            // 解析服务信息
            List<ServiceMetaInfo> serviceMetaInfoList = keyValues.stream()
                    .map(keyValue -> {
                        String key = keyValue.getKey().toString(StandardCharsets.UTF_8);
                        // 监听 key 的变化
                        watch(key);
                        String value = keyValue.getValue().toString(StandardCharsets.UTF_8);
                        return JSONUtil.toBean(value, ServiceMetaInfo.class);
                    })
                    .collect(Collectors.toList());
            // 写入服务缓存
            registryServiceCache.writeCache(serviceKey, serviceMetaInfoList);
            return serviceMetaInfoList;
        } catch (Exception e) {
            throw new RuntimeException("获取服务列表失败", e);
        }
    }

    /**
     * 监听（消费端）
     *
     * @param serviceNodeKey
     */
    @Override
    public void watch(String serviceNodeKey) {
        Watch watchClient = client.getWatchClient();
        // 之前未被监听，开启监听
        boolean newWatch = watchingKeySet.add(serviceNodeKey);
        if (newWatch) {
            watchClient.watch(ByteSequence.from(serviceNodeKey, StandardCharsets.UTF_8), response -> {
                for (WatchEvent event : response.getEvents()) {
                    switch (event.getEventType()) {
                        // key 删除时触发
                        case DELETE:
                            // 清理注册服务缓存
                            registryServiceCache.clearCache(serviceNodeKey);
                            break;
                        case PUT:
                            registryServiceCache.clearCache(serviceNodeKey);
                            break;
                        default:
                            break;
                    }
                }
            });
        }
    }




    @Override
    public void destroy() {
        System.out.println("开始销毁ETCD注册中心...");

        // 停止心跳任务
        CronUtil.stop();

        // 注销所有服务
        for (String key : localRegisterNodeKeyMap.keySet()) {
            try {
                unRegister(key);
//                kvClient.delete(ByteSequence.from(key, StandardCharsets.UTF_8));
            } catch (Exception e) {
                System.err.println("销毁时注销服务失败: " + key);
            }
        }

        // 关闭客户端
        if (leaseClient != null) {
            leaseClient.close();
        }
        if (kvClient != null) {
            kvClient.close();
        }
        if (client != null) {
            client.close();
        }

        System.out.println("ETCD注册中心销毁完成");
    }

    public static int fail = 0, total = 0;

    @Override
    public void heartBeat() {
        // 10秒执行一次心跳
        CronUtil.schedule("*/1 * * * * *", new Task() {
            @Override
            public void execute() {
                //如果leaseId为-1，说明这个客户端没有注册方法，不执行
                if (leaseId == -1) {
                    return;
                }

                if (!isConnectionHealthy()) {
                    System.err.println("ETCD连接不健康，跳过本次心跳");
                    return;
                }

                // 使用异步执行避免阻塞定时任务线程
                CompletableFuture.runAsync(() -> {

//                    for (String key : localRegisterNodeKeyMap.keySet()) {
//                        total++;
//                        try {
//                            Long leaseId = serviceLeaseMap.get(key);
//                            if (leaseId == null) {
//                                System.err.println("未找到租约ID，跳过心跳: " + key);
//                                continue;
//                            }
//
//                            // 使用keepAliveOnce续租
//                            leaseClient.keepAliveOnce(leaseId).get(5, TimeUnit.SECONDS);
////                            System.out.println("心跳续租成功: " + key + ", 租约ID: " + leaseId);
//
//                        } catch (Exception e) {
//                            System.err.println("续签失败 key: " + key);
//
//                            if (e.getCause() instanceof StatusRuntimeException) {
//                                StatusRuntimeException statusException = (StatusRuntimeException) e.getCause();
//                                System.err.println("gRPC状态: " + statusException.getStatus() +
//                                        ", 描述: " + statusException.getStatus().getDescription());
//                            }
//
//                            // 重试逻辑：尝试重新注册
//                            try {
//                                register(localRegisterNodeKeyMap.get(key));
//                                System.out.println("重新注册成功 key: " + key);
//                            } catch (Exception ex) {
//                                System.err.println("重试注册失败 key: " + key);
//                                ex.printStackTrace();
//                                fail++;
//                            }
//                        }
//
//                    }
//                    System.out.println("-------本轮心跳完毕------" + fail + "/" + total);

                    //直接续约公共id
                    try {
                        leaseClient.keepAliveOnce(leaseId).get(5, TimeUnit.SECONDS);
//                        System.out.println("心跳续租成功: " + leaseId);
                    } catch (InterruptedException e) {
                        throw new RuntimeException(e);
                    } catch (ExecutionException e) {
                        throw new RuntimeException(e);
                    } catch (TimeoutException e) {
                        throw new RuntimeException(e);
                    }
                }).exceptionally(throwable -> {
                    System.err.println("心跳任务执行异常: " + throwable.getMessage());
                    throwable.printStackTrace();
                    return null;
                });
            }
        });

        CronUtil.setMatchSecond(true);
        CronUtil.start();
        System.out.println("ETCD注册中心心跳任务已启动");
    }

    /**
     * 连接健康检查
     */
    private boolean isConnectionHealthy() {
        try {
            // 简单的健康检查：获取etcd集群信息
            client.getClusterClient().listMember().get(3, TimeUnit.SECONDS);
            return true;
        } catch (Exception e) {
            System.err.println("ETCD连接健康检查失败: " + e.getMessage());
            e.printStackTrace();

            // 尝试重新建立连接
            try {
                System.out.println("尝试重新连接ETCD...");
                // 关闭现有客户端
                if (client != null) {
                    client.close();
                }

                client = Client.builder()
                        .endpoints(registryConfig.getAddress())
                        .connectTimeout(Duration.ofMillis(registryConfig.getTimeout()))
                        .keepaliveTime(Duration.ofSeconds(30))
                        .keepaliveTimeout(Duration.ofSeconds(5))
                        .keepaliveWithoutCalls(true)
                        .build();

                kvClient = client.getKVClient();
                leaseClient = client.getLeaseClient();

                // 再次尝试健康检查
                client.getClusterClient().listMember().get(3, TimeUnit.SECONDS);
                System.out.println("ETCD重新连接成功");
                return true;
            } catch (Exception reConnectException) {
                System.err.println("ETCD重新连接失败: " + reConnectException.getMessage());
                reConnectException.printStackTrace();
            }

            return false;
        }
    }
    /**
     * 获取服务统计信息（用于监控）
     */
    public void printServiceStats() {
        System.out.println("=== 服务注册统计 ===");
        System.out.println("本地注册服务数量: " + localRegisterNodeKeyMap.size());
        System.out.println("活跃租约数量: " + serviceLeaseMap.size());
        System.out.println("本地注册服务列表: " + localRegisterNodeKeyMap);
        System.out.println("活跃租约映射: " + serviceLeaseMap);
    }
}