package com.mouse.mes.config;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
@Configuration
@ConditionalOnProperty(name="mes.face.enabled",havingValue="true")
public class FaceEnrollmentSourceConfig {
 @Bean ApplicationRunner faceEnrollmentSourceMigration(JdbcTemplate db) {
  return args -> {
   Integer tables=db.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='mm_face_template'",Integer.class);
   if(tables==null || tables==0)return;
   Integer count=db.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='mm_face_template' AND column_name='enrollment_source'",Integer.class);
   if(count!=null && count==0)db.execute("ALTER TABLE mm_face_template ADD COLUMN enrollment_source VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN'");
  };
 }
}