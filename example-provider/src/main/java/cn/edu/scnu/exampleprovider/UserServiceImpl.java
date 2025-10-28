package cn.edu.scnu.exampleprovider;

import cn.edu.scnu.examplecommon.model.User;
import cn.edu.scnu.examplecommon.service.UserService;

public class UserServiceImpl implements UserService {
    @Override
    public User getUser(User user) {
        System.out.println("用户名：" + user.getName());
        return user;
    }
}
