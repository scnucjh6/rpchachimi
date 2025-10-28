package cn.edu.scnu.exampleprovider;

import cn.edu.scnu.examplecommon.service.UserService;
import cn.edu.scnu.rpchachimi.RpcApplication;
import cn.edu.scnu.rpchachimi.config.RpcConfig;
import cn.edu.scnu.rpchachimi.registry.LocalRegistry;
import cn.edu.scnu.rpchachimi.server.HttpServer;
import cn.edu.scnu.rpchachimi.server.VertxHttpServer;

public class ExampleProvider {
    public static void main(String[] args) {

        LocalRegistry.register(UserService.class.getName(), UserServiceImpl.class);

        HttpServer server = new VertxHttpServer();

        RpcConfig rpcConfig = RpcApplication.getRpcConfig();

        server.doStart(rpcConfig.getServerPort());
    }
}
