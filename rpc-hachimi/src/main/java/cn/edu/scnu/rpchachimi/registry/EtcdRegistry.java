package cn.edu.scnu.rpchachimi.registry;

import cn.edu.scnu.rpchachimi.config.RegistryConfig;
import cn.edu.scnu.rpchachimi.model.ServiceMetaInfo;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.cron.CronUtil;
import cn.hutool.cron.task.Task;
import cn.hutool.json.JSONUtil;
import io.etcd.jetcd.*;
import io.etcd.jetcd.options.GetOption;
import io.etcd.jetcd.options.PutOption;
import io.grpc.StatusRuntimeException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

public class EtcdRegistry implements Registry {

    private Client client;
    private KV kvClient;
    private Lease leaseClient;

    private final Set<String> localRegisterNodeKeySet = new HashSet<>();
    private final ConcurrentHashMap<String, Long> serviceLeaseMap = new ConcurrentHashMap<>();

    private static final String ETCD_ROOT_PATH = "/rpc/";
    private static final long TTL = 30L;
    private static final long HEARTBEAT_INTERVAL = 10L;

    @Override
    public void init(RegistryConfig registryConfig) {
        client = Client.builder()
                .endpoints(registryConfig.getAddress())
                .connectTimeout(Duration.ofMillis(registryConfig.getTimeout()))
//                .keepaliveTime(Duration.ofSeconds(30))
//                .keepaliveTimeout(Duration.ofSeconds(5))
//                .maxInboundMessageSize(32 * 1024 * 1024)
                .build();

        kvClient = client.getKVClient();
        leaseClient = client.getLeaseClient();

        heartBeat();

        Runtime.getRuntime().addShutdownHook(new Thread(this::destroy));
    }

    @Override
    public void register(ServiceMetaInfo serviceMetaInfo) throws Exception {
        String registerKey = ETCD_ROOT_PATH + serviceMetaInfo.getServiceNodeKey();

        // 如果已注册，先清理旧租约
        if (serviceLeaseMap.containsKey(registerKey)) {
            try {
                leaseClient.revoke(serviceLeaseMap.get(registerKey)).get(5, TimeUnit.SECONDS);
                serviceLeaseMap.remove(registerKey);
            } catch (Exception e) {
                System.err.println("撤销旧租约失败: " + registerKey + ", 错误: " + e.getMessage());
            }
        }

        // 创建新租约
        long leaseId = leaseClient.grant(TTL).get(5, TimeUnit.SECONDS).getID();

        ByteSequence key = ByteSequence.from(registerKey, StandardCharsets.UTF_8);
        ByteSequence value = ByteSequence.from(JSONUtil.toJsonStr(serviceMetaInfo), StandardCharsets.UTF_8);

        PutOption putOption = PutOption.builder().withLeaseId(leaseId).build();
        kvClient.put(key, value, putOption).get(5, TimeUnit.SECONDS);

        // 更新本地缓存
        localRegisterNodeKeySet.add(registerKey);
        serviceLeaseMap.put(registerKey, leaseId);

        System.out.println("服务注册成功: " + registerKey + ", 租约ID: " + leaseId);
    }

    @Override
    public void unRegister(ServiceMetaInfo serviceMetaInfo) {
        String registerKey = ETCD_ROOT_PATH + serviceMetaInfo.getServiceNodeKey();
        try {
            // 撤销租约并删除key
            if (serviceLeaseMap.containsKey(registerKey)) {
                Long leaseId = serviceLeaseMap.get(registerKey);
                leaseClient.revoke(leaseId).get(5, TimeUnit.SECONDS);
                System.out.println("服务注销成功: " + registerKey + ", 租约ID: " + leaseId);
            } else {
                // 如果没有租约信息，直接删除key
                kvClient.delete(ByteSequence.from(registerKey, StandardCharsets.UTF_8)).get(5, TimeUnit.SECONDS);
                System.out.println("服务key删除成功: " + registerKey);
            }
        } catch (Exception e) {
            System.err.println("注销服务失败: " + registerKey);
            e.printStackTrace();
        }

        localRegisterNodeKeySet.remove(registerKey);
    }

    public void unRegister(String registerKey) {
        try {
            // 撤销租约并删除key
            if (serviceLeaseMap.containsKey(registerKey)) {
                Long leaseId = serviceLeaseMap.get(registerKey);
                leaseClient.revoke(leaseId).get(5, TimeUnit.SECONDS);
                System.out.println("服务注销成功: " + registerKey + ", 租约ID: " + leaseId);
            } else {
                // 如果没有租约信息，直接删除key
                kvClient.delete(ByteSequence.from(registerKey, StandardCharsets.UTF_8)).get(5, TimeUnit.SECONDS);
                System.out.println("服务key删除成功: " + registerKey);
            }
        } catch (Exception e) {
            System.err.println("注销服务失败: " + registerKey);
            e.printStackTrace();
        }
    }


    @Override
    public List<ServiceMetaInfo> serviceDiscovery(String serviceKey) {
        // 前缀搜索，结尾一定要加 '/'
        String searchPrefix = ETCD_ROOT_PATH + serviceKey + "/";

        try {
            // 前缀查询
            GetOption getOption = GetOption.builder().isPrefix(true).build();
            List<KeyValue> keyValues = kvClient.get(
                            ByteSequence.from(searchPrefix, StandardCharsets.UTF_8),
                            getOption)
                    .get(5, TimeUnit.SECONDS)
                    .getKvs();

            // 解析服务信息
            return keyValues.stream()
                    .map(keyValue -> {
                        String value = keyValue.getValue().toString(StandardCharsets.UTF_8);
                        return JSONUtil.toBean(value, ServiceMetaInfo.class);
                    })
                    .collect(Collectors.toList());
        } catch (Exception e) {
            throw new RuntimeException("获取服务列表失败", e);
        }
    }

    @Override
    public void destroy() {
        System.out.println("开始销毁ETCD注册中心...");

        // 停止心跳任务
        CronUtil.stop();

        // 注销所有服务
        for (String key : localRegisterNodeKeySet) {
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
        CronUtil.schedule("*/10 * * * * *", new Task() {
            @Override
            public void execute() {
                if (!isConnectionHealthy()) {
                    System.err.println("ETCD连接不健康，跳过本次心跳");
                    return;
                }

                // 使用异步执行避免阻塞定时任务线程
                CompletableFuture.runAsync(() -> {
                    for (String key : localRegisterNodeKeySet) {
                        total++;
                        try {
                            Long leaseId = serviceLeaseMap.get(key);
                            if (leaseId == null) {
                                System.err.println("未找到租约ID，跳过心跳: " + key);
                                continue;
                            }

                            // 使用keepAliveOnce续租
                            leaseClient.keepAliveOnce(leaseId).get(5, TimeUnit.SECONDS);
                            System.out.println("心跳续租成功: " + key + ", 租约ID: " + leaseId);

                        } catch (Exception e) {
                            System.err.println("续签失败 key: " + key);

                            if (e.getCause() instanceof StatusRuntimeException) {
                                StatusRuntimeException statusException = (StatusRuntimeException) e.getCause();
                                System.err.println("gRPC状态: " + statusException.getStatus() +
                                        ", 描述: " + statusException.getStatus().getDescription());
                            }

                            // 重试逻辑：尝试重新注册
                            try {
                                retryRegister(key);
                            } catch (Exception ex) {
                                System.err.println("重试注册失败 key: " + key);
                                ex.printStackTrace();
                                fail++;
                            }
                        }

                    }
                    System.out.println("-------本轮心跳完毕------" + fail + "/" + total);
                }).exceptionally(throwable -> {
                    System.err.println("心跳任务执行异常: " + throwable.getMessage());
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
            return false;
        }
    }

    /**
     * 重试注册
     */
    private void retryRegister(String registerKey) throws Exception {
        System.out.println("开始重试注册: " + registerKey);

        // 从key解析服务信息
        String serviceNodeKey = registerKey.substring(ETCD_ROOT_PATH.length());
        String[] parts = serviceNodeKey.split(":");

        if (parts.length >= 4) {
            ServiceMetaInfo serviceMetaInfo = new ServiceMetaInfo();
            serviceMetaInfo.setServiceName(parts[0]);
            serviceMetaInfo.setServiceVersion(parts[1]);
            serviceMetaInfo.setServiceHost(parts[2]);
            serviceMetaInfo.setServicePort(Integer.parseInt(parts[3]));

            // 重新注册
            register(serviceMetaInfo);
            System.out.println("重试注册成功: " + registerKey);
        } else {
            throw new IllegalArgumentException("无效的注册key格式: " + registerKey);
        }
    }

    /**
     * 获取服务统计信息（用于监控）
     */
    public void printServiceStats() {
        System.out.println("=== 服务注册统计 ===");
        System.out.println("本地注册服务数量: " + localRegisterNodeKeySet.size());
        System.out.println("活跃租约数量: " + serviceLeaseMap.size());
        System.out.println("本地注册服务列表: " + localRegisterNodeKeySet);
        System.out.println("活跃租约映射: " + serviceLeaseMap);
    }
}