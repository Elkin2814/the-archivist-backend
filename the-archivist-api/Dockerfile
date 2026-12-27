# ---------- Etapa 1: compilar el proyecto ----------
# Esta etapa trae Java completo (JDK) y Maven. Solo sirve para construir el .jar; no viaja al servidor.
FROM eclipse-temurin:17-jdk AS build
WORKDIR /app

# Primero solo lo que define las dependencias: así Docker las guarda en caché y no las vuelve a bajar
# mientras no cambies el pom.xml.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline

# Después el código. Las pruebas se corren aparte, en GitHub Actions.
COPY src/ src/
RUN ./mvnw -B -q package -DskipTests

# ---------- Etapa 2: la imagen final ----------
# Solo trae lo necesario para ejecutar (JRE): más ligera y con menos superficie de ataque.
FROM eclipse-temurin:17-jre
WORKDIR /app

# curl: lo usa el healthcheck de docker-compose para preguntarle a /actuator/health si el backend está vivo.
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*

# La app no corre como root: si alguien lograra entrar por ella, no tendría control del contenedor.
RUN useradd --system --uid 10001 --no-create-home archivist
COPY --from=build /app/target/*.jar app.jar
USER archivist

# Mismo límite de memoria que usas en local (1-backend.bat).
ENV JAVA_TOOL_OPTIONS="-Xmx512m -XX:+UseSerialGC"

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
