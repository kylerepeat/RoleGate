# 多阶段构建：Maven 编译 + JRE 运行
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /workspace

# 国内构建可加上下面这行启用阿里云 Maven 镜像（取消注释即可）：
# COPY docker/settings.xml /root/.m2/settings.xml

# 先拷贝全部 POM，利用 Docker 层缓存预拉依赖（多模块 reactor 需要 POM 齐全）
COPY pom.xml ./
COPY rolegate-gateway/pom.xml rolegate-gateway/pom.xml
COPY rolegate-sample/pom.xml rolegate-sample/pom.xml
RUN mvn -B -q -DskipTests validate dependency:go-offline || true

# 再拷贝源码编译
COPY rolegate-gateway rolegate-gateway
RUN mvn -B -q -pl rolegate-gateway -am package -DskipTests

FROM eclipse-temurin:17-jre-jammy
WORKDIR /app
COPY --from=build /workspace/rolegate-gateway/target/rolegate-gateway-1.0.0.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
