-- =====================================================================
--  Peaje IoT - Migración: recargas idempotentes
--  La app guarda las recargas que no pudo enviar (sin conexión) y las reenvía sola al volver la red.
--  Cada una lleva un UUID (id_solicitud): si llega dos veces, el servidor la aplica una sola vez.
--  NO borra datos. Se puede ejecutar más de una vez.
--
--  Uso:  mysql -u root -p peaje_iot < db/migracion_recargas.sql
--  (MariaDB 10.4+; en MySQL 8 quita "IF NOT EXISTS")
-- =====================================================================

ALTER TABLE recargas
    ADD COLUMN IF NOT EXISTS id_solicitud CHAR(36) NULL AFTER saldo_nuevo,
    ADD UNIQUE INDEX IF NOT EXISTS uq_recargas_solicitud (usuario_id, id_solicitud);
