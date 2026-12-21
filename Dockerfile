# Imagen del Backend Core para Render (Arquitectura 4.2). Multietapa: compila con el JDK y corre con el JRE.
FROM eclipse-temurin:25-jdk AS compilacion
WORKDIR /app
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY src/ src/
RUN ./mvnw -B -q package -DskipTests -Djacoco.skip=true

FROM eclipse-temurin:25-jre
WORKDIR /app
RUN useradd --system --uid 10001 scandalo
COPY --from=compilacion /app/target/scandalo-backend-*.jar app.jar
USER scandalo
EXPOSE 8080
# Límite de memoria relativo al contenedor: Render gratuito da 512 MB (supuesto I-02).
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseSerialGC"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
