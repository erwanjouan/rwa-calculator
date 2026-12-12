SPARK_BASE_IMAGE := spark-java17:3.5.1
JOB_IMAGE        := rwa-calculator:latest
NAMESPACE        := rwa-spark

# ── Build ──────────────────────────────────────────────────────────────────────

.PHONY: build
build:
	mvn clean package -q
	docker build -f docker/Dockerfile.spark-java17 -t $(SPARK_BASE_IMAGE) .
	docker build -t $(JOB_IMAGE) .

# ── Deploy ─────────────────────────────────────────────────────────────────────

.PHONY: deploy
deploy: build
	kubectl apply -f k8s/spark-cluster.yaml
	kubectl apply -f k8s/data-volume.yaml
	kubectl rollout status deployment/spark-master -n $(NAMESPACE)
	kubectl rollout status deployment/spark-worker  -n $(NAMESPACE)
	kubectl delete job rwa-job -n $(NAMESPACE) --ignore-not-found
	kubectl apply -f k8s/rwa-job.yaml
	@echo "Job submitted — follow logs with: make logs"

# ── Undeploy ───────────────────────────────────────────────────────────────────

.PHONY: undeploy
undeploy:
	kubectl delete namespace $(NAMESPACE) --ignore-not-found
	kubectl delete persistentvolume rwa-data-pv --ignore-not-found

# ── Helpers ────────────────────────────────────────────────────────────────────

.PHONY: logs
logs:
	kubectl logs -f job/rwa-job -n $(NAMESPACE)

.PHONY: run-local
run-local: build
	mkdir -p output
	docker run --rm \
	  -v $(PWD)/output:/data/output \
	  $(JOB_IMAGE) \
	  /opt/spark/bin/spark-submit \
	  --master "local[2]" \
	  /app/rwa-calculator-1.0-SNAPSHOT.jar \
	  --asOfDate 2024-12-31 \
	  --inputDir /data/input \
	  --outputDir /data/output
