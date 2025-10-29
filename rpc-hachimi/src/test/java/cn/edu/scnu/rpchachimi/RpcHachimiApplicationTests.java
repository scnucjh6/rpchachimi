package cn.edu.scnu.rpchachimi;

import cn.edu.scnu.rpchachimi.serializer.Serializer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ServiceLoader;

@SpringBootTest
class RpcHachimiApplicationTests {

    @Test
    void contextLoads() {
        // 指定序列化器
        Serializer serializer = null;
        ServiceLoader<Serializer> serviceLoader = ServiceLoader.load(Serializer.class);
        for (Serializer service : serviceLoader) {
            serializer = service;
            System.out.println(serializer.getClass().getName());
        }

    }

}
