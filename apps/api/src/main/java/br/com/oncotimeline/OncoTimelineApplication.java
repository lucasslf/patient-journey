package br.com.oncotimeline;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class OncoTimelineApplication {

  public static void main(String[] args) {
    SpringApplication.run(OncoTimelineApplication.class, args);
  }
}
