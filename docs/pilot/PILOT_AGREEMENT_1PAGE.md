# Acuerdo de Piloto Técnico (1 Hoja) — G1 CMMS

1. **Alcance:** Uso de la plataforma G1 CMMS por un periodo piloto de **90 días calendario**, limitado a **una línea o área productiva** de la planta participante.
2. **Propiedad y portabilidad de datos:** Todos los datos operativos ingresados (activos, órdenes de trabajo, lecturas, refacciones) son **propiedad exclusiva del cliente** y pueden exportarse en cualquier momento en formato estándar JSON mediante `/api/v1/tenant/export`.
3. **Sin garantía comercial durante el piloto:** El servicio se provee "tal cual" sin costo de licencia durante los 90 días; el proveedor mantiene monitoreo y soporte en horario laboral con objetivo de disponibilidad de 99.5% y respaldo diario (RPO ≤ 24h, PITR RDS 7 días).
4. **Privacidad de datos personales:** El tratamiento de nombres y correos de técnicos se rige por el [Aviso de Privacidad conforme a la LFPDPPP](./AVISO_PRIVACIDAD_LFPDPPP.md).
5. **Terminación y transición:** Cualquiera de las partes puede dar por terminado el piloto con **30 días de aviso**, entregando exportación íntegra y ejecutando borrado verificable (`DELETE /api/v1/tenant/purge`) al concluir. Al día 90, si la planta decide continuar, se acordará una cuota mensual de suscripción.
6. **Caso de estudio:** La planta autoriza publicar métricas agregadas de desempeño (órdenes atendidas, cumplimiento de preventivos, MTTR) en formato **anónimo** salvo autorización escrita en contrario.
