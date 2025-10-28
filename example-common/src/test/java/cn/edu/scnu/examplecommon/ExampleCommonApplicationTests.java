package cn.edu.scnu.examplecommon;

import cn.edu.scnu.examplecommon.model.User;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class ExampleCommonApplicationTests {

    @Test
    void contextLoads() {
        User user = new User();
        user.setName("张三");
        System.out.println(user.getName());
    }

}
