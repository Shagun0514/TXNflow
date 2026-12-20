package com.txnflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class TxnFlowApplication {
    public static void main(String[] args) {
        SpringApplication.run(TxnFlowApplication.class, args);
    }
}
