package com.g1.cmms;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.transaction.annotation.EnableTransactionManagement;

@SpringBootApplication
@EnableTransactionManagement(order = 0)
public class G1CmmsApplication {

    public static void main(String[] args) {
        SpringApplication.run(G1CmmsApplication.class, args);
    }
}
