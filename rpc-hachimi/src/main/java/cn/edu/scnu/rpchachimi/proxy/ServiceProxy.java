package cn.edu.scnu.rpchachimi.proxy;


import cn.edu.scnu.rpchachimi.RpcApplication;
import cn.edu.scnu.rpchachimi.config.RpcConfig;
import cn.edu.scnu.rpchachimi.constant.RpcConstant;
import cn.edu.scnu.rpchachimi.model.RpcRequest;
import cn.edu.scnu.rpchachimi.model.RpcResponse;
import cn.edu.scnu.rpchachimi.model.ServiceMetaInfo;
import cn.edu.scnu.rpchachimi.registry.Registry;
import cn.edu.scnu.rpchachimi.registry.RegistryFactory;
import cn.edu.scnu.rpchachimi.serializer.JdkSerializer;
import cn.edu.scnu.rpchachimi.serializer.Serializer;
import cn.edu.scnu.rpchachimi.serializer.SerializerFactory;
import cn.edu.scnu.rpchachimi.serializer.SerializerKeys;
import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.util.List;

/**
 * 服务代理（JDK 动态代理）
 */
public class ServiceProxy implements InvocationHandler {

    /**
     * 调用代理
     *
     * @return
     * @throws Throwable
     */
    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        // 指定序列化器
//        final Serializer serializer = new JdkSerializer();

        final Serializer serializer = SerializerFactory.getInstance(RpcApplication.getRpcConfig().getSerializer());

        System.out.println("使用序列化器进行序列化：" + serializer.getClass().getName());

        // 构造请求
        RpcRequest rpcRequest = RpcRequest.builder()
                .serviceName(method.getDeclaringClass().getName())
                .methodName(method.getName())
                .parameterTypes(method.getParameterTypes())
                .args(args)
                .build();
        try {
            // 序列化
            byte[] bodyBytes = serializer.serialize(rpcRequest);

            RpcConfig rpcConfig = RpcApplication.getRpcConfig();
            Registry registry = RegistryFactory.getInstance(rpcConfig.getRegistryConfig().getRegistry());

            ServiceMetaInfo serviceMetaInfo = new ServiceMetaInfo();
            serviceMetaInfo.setServiceName(method.getDeclaringClass().getName());

            List<ServiceMetaInfo> serviceMetaInfoList = registry.serviceDiscovery(serviceMetaInfo.getServiceKey());

            if (serviceMetaInfoList.size() == 0) {
                throw new RuntimeException("未找到服务");
            }

            //TODO 当前取匹配接口名的第一个服务，版本默认为1.0
            ServiceMetaInfo selectServiceMetaInfo = serviceMetaInfoList.get(0);

            try (HttpResponse httpResponse = HttpRequest.post(selectServiceMetaInfo.getServiceAddress())
                    .body(bodyBytes)
                    .execute()) {
                byte[] result = httpResponse.bodyBytes();
                // 反序列化
                RpcResponse rpcResponse = serializer.deserialize(result, RpcResponse.class);
                return rpcResponse.getData();
            }
        } catch (IOException e) {
            e.printStackTrace();
        }

        return null;
    }
}

