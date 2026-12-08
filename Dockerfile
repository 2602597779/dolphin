# Dolphin 多阶段镜像:构建与运行分离,运行层只带 JRE + 应用 jar。
# 构建:docker build -t dolphin:local .
# 运行:docker run --rm -p 8080:8080 -e SPRING_PROFILES_ACTIVE=offline dolphin:local
# 说明:镜像内不写入任何 API Key/webhook 凭证,一律运行时环境变量注入。

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

# 先只拷 pom 拉依赖,利用 Docker 层缓存:源码变化不重复下载依赖
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app

# 非 root 运行;数据目录用于 H2 文件库(容器内 /app/data,由 compose 挂卷持久化)
RUN useradd --system --create-home --uid 10001 dolphin \
    && mkdir -p /app/data && chown -R dolphin:dolphin /app
USER dolphin

COPY --from=build /workspace/target/dolphin-*.jar /app/dolphin.jar

EXPOSE 8080
ENV SPRING_PROFILES_ACTIVE=offline \
    JAVA_OPTS="-XX:MaxRAMPercentage=75.0"

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/dolphin.jar"]
