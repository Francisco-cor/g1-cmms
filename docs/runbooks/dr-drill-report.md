# Backup & Restore DR Drill Report (F5)

> **Scope Notice (Golden Rule):** Executed locally via [pg-backup-restore-drill.sh](../../scripts/dr/pg-backup-restore-drill.sh) against PostgreSQL 17.12 (`g1_dev`, 25 schema tables with forced RLS). AWS RDS Point-in-Time Recovery (PITR) RTO is measured separately once deployed to AWS.

## Measured Run (2026-12-28)

- **Script:** `scripts/dr/pg-backup-restore-drill.sh`
- **Engine:** PostgreSQL `17.12` (custom-format `pg_dump -Fc` → fresh `CREATE DATABASE` → `pg_restore`)
- **Dump Duration:** `349 ms`
- **Restore Duration:** `456 ms`
- **Total Measured Local RTO:** `805 ms`
- **Integrity Verification:** `25/25` tables restored (`tenants_src = 1`, `tenants_dst = 1`), zero restore errors.
- **Target Production Policy (RDS):** Automated daily snapshots + continuous WAL archiving (`backup_retention_period = 7` days in `infra/terraform/modules/rds/main.tf`), RPO ≤ 5 min (PITR), target RTO < 30 min.
