# Runbook 03: Secret Revocation and Emergency Rotation

- **Triggering Alert:** Auth failures (`401`/`500`) after credential rotation, suspected secret compromise, or `PSQLException: password authentication failed for user "g1_app"`.

## 1. Immediate Rotation Procedure

1. Rotate the compromised credential in AWS Secrets Manager (`g1-cmms-prod/db/app` or `g1-cmms-prod/keycloak/client`):
   ```bash
   aws secretsmanager put-secret-value \
     --secret-id g1-cmms-prod/db/app \
     --secret-string '{"username":"g1_app","password":"<NEW_STRONG_PASSWORD>"}'
   ```
2. Update the PostgreSQL role password via `g1_owner` (if DB secret):
   ```sql
   ALTER ROLE g1_app WITH PASSWORD '<NEW_STRONG_PASSWORD>';
   ```
3. Trigger a zero-downtime rolling restart of the ECS `api` service so tasks pull the new secret version:
   ```bash
   aws ecs update-service --cluster g1-cmms-prod-cluster --service g1-cmms-prod-api --force-new-deployment
   aws ecs wait services-stable --cluster g1-cmms-prod-cluster --services g1-cmms-prod-api
   ```

## 2. Verification

- Confirm `/actuator/health` returns `200 UP` across all running ECS tasks.
- Confirm old credentials are rejected and `audit_log` / CloudTrail reflects the rotation.
