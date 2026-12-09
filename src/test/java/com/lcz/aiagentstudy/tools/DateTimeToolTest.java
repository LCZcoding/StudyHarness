package com.lcz.aiagentstudy.tools;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

@Tag("configured-services")
@SpringBootTest
class DateTimeToolTest {

    @Test
    void getCurrentTime() {
        DateTimeTool dateTimeTool = new DateTimeTool();
        String currentTime = dateTimeTool.getCurrentTime();
        System.out.println(currentTime);
    }
}