# 后端镜像：多阶段构建（Maven 编译 → JRE 运行），仅用于部署，不改变本地开发方式
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

# 先只拷 pom 下载依赖，源码变更时可复用这一层缓存
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -q clean package -DskipTests

FROM eclipse-temurin:17-jre
WORKDIR /app

# 时区与数据库连接串中的 Asia/Shanghai 保持一致（日志时间、提醒计算正确）
ENV TZ=Asia/Shanghai
COPY --from=build /build/target/*.jar app.jar

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]