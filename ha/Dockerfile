FROM eclipse-temurin:21-jre
COPY target/erp-ha.jar /app.jar
ENTRYPOINT ["java","-Xms128m","-Xmx256m","-jar","/app.jar"]
