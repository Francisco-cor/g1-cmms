# Runbook 01: ECS Task Crash Under Load

- **Triggering Alert:** `HighErrorBudgetBurnFast` (1h/5m burn rate ≥ 14.4) or ALB `HTTPCode_Target_5XX_Count` spike accompanied by `ECS RunningTaskCount < DesiredCount`.
- **Owner:** On-call Backend Engineer

## 1. Triage (First 5 Minutes)

1. Check ECS service events and stopped task exit codes:
   ```bash
   aws ecs describe-services --cluster g1-cmms-prod-cluster --services g1-cmms-prod-api
   aws ecs list-tasks --cluster g1-cmms-prod-cluster --service-name g1-cmms-prod-api --desired-status STOPPED
   ```
2. Inspect exit reason (`OutOfMemoryError`, `137 SIGKILL`, failed `/actuator/health`, or unhandled exception in CloudWatch `/ecs/g1-cmms-prod/api`).

## 2. Immediate Mitigation

- If a recent deployment triggered the crash: verify ECS deployment circuit breaker rolled back to the previous healthy task definition; if stuck, force-deploy the previous task revision:
  ```bash
  aws ecs update-service --cluster g1-cmms-prod-cluster --service g1-cmms-prod-api --task-definition g1-cmms-prod-api:<LAST_GOOD_REV>
  ```
- If traffic spike caused OOM or saturation: scale desired count from `2` to `4` temporarily while keeping `DB_POOL_MAX * tasks < RDS max_connections - 15`.

## 3. Verification & Post-Incident

- Confirm ALB target group shows all tasks `healthy`, 5xx rate returns to 0%, and `outbox_events` PENDING queue drains cleanly.
- File a blameless postmortem within 48 hours if > 5% of the 28-day error budget was consumed.
