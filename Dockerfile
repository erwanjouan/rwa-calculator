# RWA Calculator job image.
# Base: spark-java17:3.5.1 (Spark 3.5.1 on Java 17 — see docker/Dockerfile.spark-java17).
#
# Build order:
#   1. mvn clean package
#   2. docker build -f docker/Dockerfile.spark-java17 -t spark-java17:3.5.1 .
#   3. docker build -t rwa-calculator:latest .

FROM spark-java17:3.5.1

USER root

# Fat JAR (built by: mvn clean package)
COPY target/rwa-calculator-1.0-SNAPSHOT.jar /app/rwa-calculator-1.0-SNAPSHOT.jar

# Default input data bundled in the image; can be overridden by a PVC mount at /data/input
COPY src/main/resources/input/ /data/input/

# Output directory; in K8s this will be the PVC mount point
RUN mkdir -p /data/output && chown -R 185:185 /app /data

USER 185
