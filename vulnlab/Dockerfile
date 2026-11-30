# 경고: 의도적으로 취약한 실습용 이미지가 만들어질 수 있다(JAR 인자와 프로파일에 따라). 로컬 127.0.0.1 에서만 실행한다.
FROM eclipse-temurin:21-jre-noble
ARG JAR
RUN useradd --system --uid 1001 lab
USER lab
WORKDIR /app
COPY ${JAR} app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-Xmx256m", "-jar", "app.jar"]
