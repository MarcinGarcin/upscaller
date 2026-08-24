#!/bin/bash

cd auth-service
./mvnw spring-boot:run &
AUTH_PID=$!

cd ../api-gateway
./mvnw spring-boot:run &
GATEWAY_PID=$!

cd ../task-service
./mvnw spring-boot:run &
TASK_SERVICE_PID=$!

cd ..

echo "Auth Service PID: $AUTH_PID"
echo "API Gateway PID: $GATEWAY_PID"
echo "Task Service PID: $TASK_SERVICE_PID"

trap "kill $AUTH_PID $GATEWAY_PID $TASK_SERVICE_PID; exit" SIGINT SIGTERM

wait