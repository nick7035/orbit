# 1단계: 빌드 (Maven + JDK 25)
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /app
COPY pom.xml .
# 라이브러리를 먼저 받아 두면, 코드만 바뀌었을 때 다시 받지 않아서 빌드가 빨라요
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package -DskipTests \
    && cp target/*.jar app.jar \
    && java -Djarmode=tools -jar app.jar extract --layers --destination extracted
# jar 를 "라이브러리"와 "우리 코드"로 나눠 담아요 (Spring Boot 레이어).
# 라이브러리(약 60MB)는 거의 안 바뀌어서, 코드만 고친 배포는 몇 MB 만 새로 올리고 받아요

# 2단계: 실행 (JRE 만 있는 작은 이미지)
FROM eclipse-temurin:25-jre
WORKDIR /app
# 팀 클라우드 문서 미리보기: PPT·워드·엑셀을 PDF 로 바꾸는 LibreOffice (화면 없는 버전) + 한글 글꼴
# 한글 글꼴이 없으면 미리보기에서 한글이 네모(□)로 깨져요
RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        libreoffice-writer-nogui libreoffice-calc-nogui libreoffice-impress-nogui fonts-noto-cjk \
    && rm -rf /var/lib/apt/lists/* /usr/share/doc/* /usr/share/man/*
RUN useradd --system --uid 10001 orbit && mkdir -p /app/data/uploads && chown -R orbit /app/data
# 잘 안 바뀌는 것부터 차례로 담아요. 앞 레이어가 같으면 도커가 다시 만들지도, 다시 올리지도 않아요
COPY --from=build /app/extracted/dependencies/ ./
COPY --from=build /app/extracted/spring-boot-loader/ ./
COPY --from=build /app/extracted/snapshot-dependencies/ ./
COPY --from=build /app/extracted/application/ ./
USER orbit
# 팀 클라우드 업로드 파일 (docker-compose 의 uploads 볼륨이 여기에 붙어요)
ENV STORAGE_DIR=/app/data/uploads
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
