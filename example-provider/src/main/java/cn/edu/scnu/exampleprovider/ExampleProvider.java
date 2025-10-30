package cn.edu.scnu.exampleprovider;

import cn.edu.scnu.examplecommon.service.UserService;
import cn.edu.scnu.rpchachimi.RpcApplication;
import cn.edu.scnu.rpchachimi.config.RegistryConfig;
import cn.edu.scnu.rpchachimi.config.RpcConfig;
import cn.edu.scnu.rpchachimi.constant.RpcConstant;
import cn.edu.scnu.rpchachimi.model.ServiceMetaInfo;
import cn.edu.scnu.rpchachimi.registry.LocalRegistry;
import cn.edu.scnu.rpchachimi.registry.Registry;
import cn.edu.scnu.rpchachimi.registry.RegistryFactory;
import cn.edu.scnu.rpchachimi.server.HttpServer;
import cn.edu.scnu.rpchachimi.server.VertxHttpServer;

public class ExampleProvider {
    public static void main(String[] args) {

        LocalRegistry.register(UserService.class.getName(), UserServiceImpl.class);

        //注册中心
        RpcConfig rpcConfig = RpcApplication.getRpcConfig();
        RegistryConfig registryConfig = rpcConfig.getRegistryConfig();
        Registry registry = RegistryFactory.getInstance(registryConfig.getRegistry());

        ServiceMetaInfo serviceMetaInfo = new ServiceMetaInfo();
        serviceMetaInfo.setServiceName(UserService.class.getName());
        serviceMetaInfo.setServiceHost(rpcConfig.getServerHost());
        serviceMetaInfo.setServicePort(rpcConfig.getServerPort());

        try {
            registry.register(serviceMetaInfo);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        HttpServer server = new VertxHttpServer();
        server.doStart(rpcConfig.getServerPort());
    }
}
