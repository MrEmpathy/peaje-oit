-- =====================================================================
--  Peaje IoT - Migración: seguridad de la autenticación
--  - Bloqueo de la cuenta tras 3 contraseñas incorrectas (lo quita un administrador)
--  - Contraseña temporal entregada por el administrador (obliga a cambiarla)
--  - Revocación de sesiones: al cerrar sesión y al cambiar la contraseña
--  NO borra datos. Se puede ejecutar más de una vez. Requiere migracion_admin.sql.
--
--  Uso:  mysql -u root -p peaje_iot < db/migracion_seguridad.sql
--  (MariaDB 10.4+; en MySQL 8 quita "IF NOT EXISTS" de las líneas ADD COLUMN)
-- =====================================================================

ALTER TABLE usuarios
    ADD COLUMN IF NOT EXISTS intentos_fallidos TINYINT UNSIGNED NOT NULL DEFAULT 0 AFTER rol,
    ADD COLUMN IF NOT EXISTS bloqueado_en DATETIME NULL AFTER intentos_fallidos,
    ADD COLUMN IF NOT EXISTS debe_cambiar_password TINYINT(1) NOT NULL DEFAULT 0 AFTER bloqueado_en,
    ADD COLUMN IF NOT EXISTS token_version INT UNSIGNED NOT NULL DEFAULT 0 AFTER debe_cambiar_password;

CREATE TABLE IF NOT EXISTS tokens_revocados (
    jti         CHAR(32)     NOT NULL,
    usuario_id  INT UNSIGNED NOT NULL,
    expira      DATETIME     NOT NULL,
    revocado_en DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (jti),
    KEY idx_revocados_expira (expira),
    CONSTRAINT fk_revocados_usuario FOREIGN KEY (usuario_id)
        REFERENCES usuarios (id) ON DELETE CASCADE
) ENGINE=InnoDB;
