package lab;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 경고: 프로파일 vulnerable 은 의도적으로 취약하다. 로컬 컨테이너 안에서만, 127.0.0.1 에만 열어서 쓴다. */
@SpringBootApplication
public class LabApplication {
    public static void main(String[] args) { SpringApplication.run(LabApplication.class, args); }
}
