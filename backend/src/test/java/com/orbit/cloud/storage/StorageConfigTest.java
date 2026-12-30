package com.orbit.cloud.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 서비스가 받는 StorageService: S3 가 있으면 S3, 없으면 공용 DB. 다른 저장소 빈이 같이 있어도 하나로 정해져요 */
class StorageConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(StorageConfig.class)
            .withBean(SharedStorageService.class, () -> mock(SharedStorageService.class))
            .withBean(LocalStorageService.class, () -> mock(LocalStorageService.class));

    @Test
    void 버킷이_비어_있으면_공용_DB_저장소를_쓴다() {
        runner.withBean(S3BlobStore.class, () -> mock(S3BlobStore.class)).run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx).doesNotHaveBean(S3BlobStore.class);
            assertThat(ctx.getBean(StorageService.class)).isSameAs(ctx.getBean(SharedStorageService.class));
        });
    }

    @Test
    void RDS에_붙는데_버킷이_없으면_시작하지_않는다() {
        runner.withPropertyValues(
                "spring.datasource.url=jdbc:postgresql://orbit.abc.ap-northeast-2.rds.amazonaws.com:5432/orbit")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void RDS에_붙고_버킷이_있으면_S3_저장소를_쓴다() {
        runner.withPropertyValues(
                        "spring.datasource.url=jdbc:postgresql://orbit.abc.ap-northeast-2.rds.amazonaws.com:5432/orbit",
                        "orbit.storage.s3.bucket=orbit-files")
                .withBean(S3BlobStore.class, () -> mock(S3BlobStore.class)).run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(StorageService.class)).isInstanceOf(S3StorageService.class);
                });
    }

    @Test
    void 버킷이_있으면_S3_저장소를_쓴다() {
        runner.withPropertyValues("orbit.storage.s3.bucket=orbit-files")
                .withBean(S3BlobStore.class, () -> mock(S3BlobStore.class)).run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(StorageService.class)).isInstanceOf(S3StorageService.class);
                });
    }
}
