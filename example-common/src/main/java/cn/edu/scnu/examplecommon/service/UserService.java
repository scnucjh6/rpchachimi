package cn.edu.scnu.examplecommon.service;

import cn.edu.scnu.examplecommon.model.User;

public interface UserService {

    User getUser(User user);

    default String getName() {
        return "hachimi";
    }
}
