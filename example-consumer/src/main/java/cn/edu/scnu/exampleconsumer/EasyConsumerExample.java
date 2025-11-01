package cn.edu.scnu.exampleconsumer;

import cn.edu.scnu.examplecommon.model.User;
import cn.edu.scnu.examplecommon.service.UserService;
import cn.edu.scnu.rpchachimi.RpcApplication;
import cn.edu.scnu.rpchachimi.config.ConfigUtils;
import cn.edu.scnu.rpchachimi.config.RpcConfig;
import cn.edu.scnu.rpchachimi.constant.RpcConstant;
import cn.edu.scnu.rpchachimi.proxy.ServiceProxyFactory;

public class EasyConsumerExample {

    public static void main(String[] args) {
        UserService userService = ServiceProxyFactory.getProxy(UserService.class);


        User user = new User();
        user.setName("hachimi");

        User newUser = userService.getUser(user);
        newUser = userService.getUser(user);

        if (newUser != null) {
            System.out.println(newUser.getName());
        }
        else {
            System.out.println("user==null");
        }

//        System.out.println(userService.getName());


    }
}
