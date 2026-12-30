package com.orbit.cloud.storage;

import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 서비스들이 쓰는 저장소(StorageService)를 골라요.
 * S3_BUCKET 이 있으면 S3, 없으면 지금처럼 공용 DB(SharedStorageService).
 * AWS RDS 에는 파일 내용을 넣지 않아요: RDS 에 붙는데 S3_BUCKET 이 없으면 서버가 시작하지 않아요.
 */
@Configuration
class StorageConfig {

    @Bean
    @Primary
    StorageService storageService(SharedStorageService shared, Optional<S3BlobStore> s3,
                                  @Value("${spring.datasource.url:}") String dbUrl) {
        if (s3.isEmpty() && dbUrl.contains(".rds.amazonaws.com")) {
            throw new IllegalStateException(
                    "AWS RDS 에 붙을 때는 파일을 S3 에 저장해야 해요. .env 에 S3_BUCKET 과 AWS 키를 넣어 주세요 "
                            + "(그대로 켜면 업로드 파일이 RDS 에 들어가요)");
        }
        return s3.<StorageService>map(store -> new S3StorageService(store, shared)).orElse(shared);
    }
}
