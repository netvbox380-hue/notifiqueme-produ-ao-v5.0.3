-- Script de criação das tabelas para o Notifique-Me
-- PostgreSQL - Render

-- ============================
-- Criar tipos ENUM
-- ============================
DO $$ BEGIN
    CREATE TYPE status AS ENUM ('active', 'suspended', 'expired');
EXCEPTION
    WHEN duplicate_object THEN null;
END $$;

DO $$ BEGIN
    CREATE TYPE plan AS ENUM ('basic', 'pro', 'enterprise');
EXCEPTION
    WHEN duplicate_object THEN null;
END $$;

DO $$ BEGIN
    CREATE TYPE role AS ENUM ('user', 'admin', 'owner', 'reseller');
EXCEPTION
    WHEN duplicate_object THEN null;
END $$;

DO $$ BEGIN
    CREATE TYPE priority AS ENUM ('normal', 'important', 'urgent');
EXCEPTION
    WHEN duplicate_object THEN null;
END $$;

DO $$ BEGIN
    CREATE TYPE "targetType" AS ENUM ('all', 'users', 'groups');
EXCEPTION
    WHEN duplicate_object THEN null;
END $$;

DO $$ BEGIN
    CREATE TYPE recurrence AS ENUM ('none', 'hourly', 'daily', 'weekly', 'monthly', 'yearly');
EXCEPTION
    WHEN duplicate_object THEN null;
END $$;

DO $$ BEGIN
    CREATE TYPE "deliveryStatus" AS ENUM ('sent', 'delivered', 'failed', 'read');
EXCEPTION
    WHEN duplicate_object THEN null;
END $$;

-- ✅ faltava no SQL (existe no Drizzle)
DO $$ BEGIN
    CREATE TYPE "deliveryFeedback" AS ENUM ('liked', 'renew', 'disliked');
EXCEPTION
    WHEN duplicate_object THEN null;
END $$;

-- ============================
-- Tabela de Tenants
-- ============================
CREATE TABLE IF NOT EXISTS tenants (
    id SERIAL PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    slug VARCHAR(100) NOT NULL UNIQUE,
    "ownerId" INTEGER,
    status status NOT NULL DEFAULT 'active',
    plan plan NOT NULL DEFAULT 'basic',
    "subscriptionExpiresAt" TIMESTAMP,
    "brandName" VARCHAR(255),
    "brandLogoUrl" VARCHAR(500),
    "brandPrimaryColor" VARCHAR(32),
    "supportPhone" VARCHAR(64),
    "pixKey" VARCHAR(255),
    "mercadoPagoLink" VARCHAR(500),
    "createdAt" TIMESTAMP NOT NULL DEFAULT NOW(),
    "updatedAt" TIMESTAMP NOT NULL DEFAULT NOW()
);



ALTER TABLE IF EXISTS tenants ADD COLUMN IF NOT EXISTS "brandName" VARCHAR(255);
ALTER TABLE IF EXISTS tenants ADD COLUMN IF NOT EXISTS "brandLogoUrl" VARCHAR(500);
ALTER TABLE IF EXISTS tenants ADD COLUMN IF NOT EXISTS "brandPrimaryColor" VARCHAR(32);
ALTER TABLE IF EXISTS tenants ADD COLUMN IF NOT EXISTS "supportPhone" VARCHAR(64);
ALTER TABLE IF EXISTS tenants ADD COLUMN IF NOT EXISTS "pixKey" VARCHAR(255);
ALTER TABLE IF EXISTS tenants ADD COLUMN IF NOT EXISTS "mercadoPagoLink" VARCHAR(500);

-- ============================
-- Créditos diários por tenant (1 delivery = 1 crédito)
-- ============================
CREATE TABLE IF NOT EXISTS tenant_daily_usage (
    id SERIAL PRIMARY KEY,
    "tenantId" INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    day VARCHAR(10) NOT NULL, -- YYYY-MM-DD (UTC)
    "creditsUsed" INTEGER NOT NULL DEFAULT 0,
    "updatedAt" TIMESTAMP NOT NULL DEFAULT NOW(),
    CONSTRAINT uniq_tenant_daily_usage_tenant_day UNIQUE ("tenantId", day)
);

CREATE INDEX IF NOT EXISTS idx_tenant_daily_usage_day ON tenant_daily_usage(day);

-- ============================
-- Tabela de Usuários
-- ============================
CREATE TABLE IF NOT EXISTS users (
    id SERIAL PRIMARY KEY,
    "tenantId" INTEGER REFERENCES tenants(id) ON DELETE SET NULL,
    "createdByAdminId" INTEGER,
    "openId" VARCHAR(64) NOT NULL UNIQUE,
    name TEXT,
    email VARCHAR(320),
    "loginMethod" VARCHAR(64),
    "passwordHash" TEXT,
    "announcementEnabled" BOOLEAN NOT NULL DEFAULT FALSE,
    "announcementBody" TEXT,
    role role NOT NULL DEFAULT 'user',
    "createdAt" TIMESTAMP NOT NULL DEFAULT NOW(),
    "updatedAt" TIMESTAMP NOT NULL DEFAULT NOW(),
    "lastSignedIn" TIMESTAMP NOT NULL DEFAULT NOW()
);

-- Garantir colunas novas em bases existentes (sem apagar dados)
ALTER TABLE IF EXISTS users ADD COLUMN IF NOT EXISTS "createdByAdminId" INTEGER;
ALTER TABLE IF EXISTS users ADD COLUMN IF NOT EXISTS "passwordHash" TEXT;
ALTER TABLE IF EXISTS users ADD COLUMN IF NOT EXISTS "announcementEnabled" BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE IF EXISTS users ADD COLUMN IF NOT EXISTS "announcementBody" TEXT;

-- ============================
-- Tabela de Grupos
-- ============================
CREATE TABLE IF NOT EXISTS groups (
    id SERIAL PRIMARY KEY,
    "tenantId" INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    "createdByAdminId" INTEGER NOT NULL,
    name VARCHAR(255) NOT NULL,
    description TEXT,
    "createdAt" TIMESTAMP NOT NULL DEFAULT NOW(),
    "updatedAt" TIMESTAMP NOT NULL DEFAULT NOW()
);

-- ✅ garantir coluna em bases existentes
ALTER TABLE IF EXISTS groups ADD COLUMN IF NOT EXISTS "createdByAdminId" INTEGER;

-- ============================
-- Tabela user_groups
-- ============================
CREATE TABLE IF NOT EXISTS user_groups (
    id SERIAL PRIMARY KEY,
    "userId" INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    "groupId" INTEGER NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
    "createdAt" TIMESTAMP NOT NULL DEFAULT NOW(),
    UNIQUE("userId", "groupId")
);

-- ============================
-- Tabela de Notificações
-- ============================
CREATE TABLE IF NOT EXISTS notifications (
    id SERIAL PRIMARY KEY,
    "tenantId" INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    title VARCHAR(255) NOT NULL,
    content TEXT NOT NULL,
    priority priority NOT NULL DEFAULT 'normal',
    "createdBy" INTEGER NOT NULL REFERENCES users(id),
    "createdAt" TIMESTAMP NOT NULL DEFAULT NOW(),
    "targetType" "targetType" NOT NULL DEFAULT 'all',
    "targetIds" JSONB,
    "imageUrl" VARCHAR(500),
    "isScheduled" BOOLEAN DEFAULT FALSE,
    "scheduledFor" TIMESTAMP,
    recurrence recurrence DEFAULT 'none',
    "scheduleId" INTEGER,
    "isActive" BOOLEAN DEFAULT TRUE
);

ALTER TABLE IF EXISTS notifications ADD COLUMN IF NOT EXISTS "scheduleId" INTEGER;

-- ============================
-- Tabela de Agendamentos
-- ============================
CREATE TABLE IF NOT EXISTS schedules (
    id SERIAL PRIMARY KEY,
    "tenantId" INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    title VARCHAR(255) NOT NULL,
    content TEXT NOT NULL,
    priority priority NOT NULL DEFAULT 'normal',
    "createdBy" INTEGER NOT NULL REFERENCES users(id),
    "createdAt" TIMESTAMP NOT NULL DEFAULT NOW(),
    "targetType" "targetType" NOT NULL DEFAULT 'all',
    "targetIds" JSONB,
    "imageUrl" VARCHAR(500),
    "scheduledFor" TIMESTAMP NOT NULL,
    recurrence recurrence DEFAULT 'none',
    "isActive" BOOLEAN DEFAULT TRUE,
    "lastExecutedAt" TIMESTAMP,
    "lastRunAt" TIMESTAMP,
    "lastRunStatus" VARCHAR(24),
    "lastRunMessage" TEXT,
    "lastNotificationId" INTEGER,
    "lastTargetCount" INTEGER DEFAULT 0,
    "lastSuccessCount" INTEGER DEFAULT 0,
    "lastFailureCount" INTEGER DEFAULT 0,
    -- ✅ motor de recorrência usa isso como “próxima execução”
    "nextRunAt" TIMESTAMP
);

-- ✅ garantir coluna/índice em bases existentes (sem apagar dados)
ALTER TABLE IF EXISTS schedules ADD COLUMN IF NOT EXISTS "nextRunAt" TIMESTAMP;
ALTER TABLE IF EXISTS schedules ADD COLUMN IF NOT EXISTS "lastRunAt" TIMESTAMP;
ALTER TABLE IF EXISTS schedules ADD COLUMN IF NOT EXISTS "lastRunStatus" VARCHAR(24);
ALTER TABLE IF EXISTS schedules ADD COLUMN IF NOT EXISTS "lastRunMessage" TEXT;
ALTER TABLE IF EXISTS schedules ADD COLUMN IF NOT EXISTS "lastNotificationId" INTEGER;
ALTER TABLE IF EXISTS schedules ADD COLUMN IF NOT EXISTS "lastTargetCount" INTEGER DEFAULT 0;
ALTER TABLE IF EXISTS schedules ADD COLUMN IF NOT EXISTS "lastSuccessCount" INTEGER DEFAULT 0;
ALTER TABLE IF EXISTS schedules ADD COLUMN IF NOT EXISTS "lastFailureCount" INTEGER DEFAULT 0;

CREATE INDEX IF NOT EXISTS idx_schedules_due
ON schedules ("isActive", "nextRunAt");

-- ============================
-- Tabela de Entregas (Inbox)
-- ============================
CREATE TABLE IF NOT EXISTS deliveries (
    id SERIAL PRIMARY KEY,
    "tenantId" INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    "notificationId" INTEGER NOT NULL REFERENCES notifications(id) ON DELETE CASCADE,
    "userId" INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status "deliveryStatus" NOT NULL DEFAULT 'sent',
    "deliveredAt" TIMESTAMP,
    "readAt" TIMESTAMP,
    "isRead" BOOLEAN DEFAULT FALSE,
    "errorMessage" TEXT,
    -- ✅ faltava no SQL (existe no Drizzle)
    feedback TEXT,
    "feedbackAt" TIMESTAMP
);

-- ✅ garantir colunas em bases existentes
ALTER TABLE IF EXISTS deliveries ADD COLUMN IF NOT EXISTS feedback TEXT;
ALTER TABLE IF EXISTS deliveries ADD COLUMN IF NOT EXISTS "feedbackAt" TIMESTAMP;

-- ============================
-- Tabela de Arquivos
-- ============================
CREATE TABLE IF NOT EXISTS files (
    id SERIAL PRIMARY KEY,
    "tenantId" INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    filename VARCHAR(255) NOT NULL,
    "fileKey" VARCHAR(500) NOT NULL,
    url VARCHAR(500) NOT NULL,
    "mimeType" VARCHAR(100),
    "fileSize" INTEGER,
    "uploadedBy" INTEGER NOT NULL REFERENCES users(id),
    "uploadedAt" TIMESTAMP NOT NULL DEFAULT NOW(),
    "relatedNotificationId" INTEGER REFERENCES notifications(id) ON DELETE SET NULL,
    "isPublic" BOOLEAN
);

-- Additive upload lifecycle tracking (legacy files remain untouched).
CREATE TABLE IF NOT EXISTS file_upload_lifecycle (
  file_id integer PRIMARY KEY REFERENCES files(id) ON DELETE CASCADE,
  state varchar(24) NOT NULL DEFAULT 'PENDING',
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz NOT NULL,
  confirmed_at timestamptz,
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT file_upload_lifecycle_state_check CHECK (state IN ('PENDING', 'CONFIRMED', 'REJECTED', 'EXPIRED', 'CLEANUP_PENDING', 'DELETED')),
  CONSTRAINT file_upload_lifecycle_expiry_check CHECK (expires_at > created_at),
  CONSTRAINT file_upload_lifecycle_confirmation_check CHECK (state <> 'CONFIRMED' OR confirmed_at IS NOT NULL)
);
CREATE INDEX IF NOT EXISTS idx_file_upload_lifecycle_state_expiry ON file_upload_lifecycle(state, expires_at);

-- ============================
-- Tabela de Logs
-- ============================
CREATE TABLE IF NOT EXISTS logs (
    id SERIAL PRIMARY KEY,
    "tenantId" INTEGER REFERENCES tenants(id) ON DELETE SET NULL,
    "createdByAdminId" INTEGER,
    "userId" INTEGER REFERENCES users(id) ON DELETE SET NULL,
    action VARCHAR(255) NOT NULL,
    "entityType" VARCHAR(100),
    "entityId" INTEGER,
    details TEXT,
    "createdAt" TIMESTAMP NOT NULL DEFAULT NOW()
);

-- ✅ garantir coluna em bases existentes
ALTER TABLE IF EXISTS logs ADD COLUMN IF NOT EXISTS "createdByAdminId" INTEGER;

-- ============================
-- Índices para performance
-- ============================
CREATE INDEX IF NOT EXISTS idx_users_tenant ON users("tenantId");
CREATE INDEX IF NOT EXISTS idx_users_openid ON users("openId");
CREATE INDEX IF NOT EXISTS idx_users_email ON users(email);
CREATE INDEX IF NOT EXISTS idx_users_role ON users(role);

CREATE INDEX IF NOT EXISTS idx_groups_tenant ON groups("tenantId");

CREATE INDEX IF NOT EXISTS idx_notifications_tenant ON notifications("tenantId");
CREATE INDEX IF NOT EXISTS idx_notifications_created ON notifications("createdAt");

CREATE INDEX IF NOT EXISTS idx_deliveries_notification ON deliveries("notificationId");
CREATE INDEX IF NOT EXISTS idx_deliveries_user ON deliveries("userId");

CREATE INDEX IF NOT EXISTS idx_schedules_tenant ON schedules("tenantId");
CREATE INDEX IF NOT EXISTS idx_schedules_scheduled ON schedules("scheduledFor");

CREATE INDEX IF NOT EXISTS idx_logs_tenant ON logs("tenantId");
CREATE INDEX IF NOT EXISTS idx_logs_created ON logs("createdAt");

-- ============================
-- Comentários
-- ============================
COMMENT ON TABLE tenants IS 'Clientes/Empresas que compram licença do sistema';
COMMENT ON TABLE users IS 'Usuários do sistema (owner, admin, user)';
COMMENT ON TABLE groups IS 'Grupos de usuários para segmentação de notificações';
COMMENT ON TABLE notifications IS 'Notificações enviadas para usuários';
COMMENT ON TABLE schedules IS 'Agendamentos de notificações futuras';
COMMENT ON TABLE deliveries IS 'Log de entrega e leitura de notificações';
COMMENT ON TABLE files IS 'Arquivos enviados (imagens, vídeos)';
COMMENT ON TABLE logs IS 'Logs de ações do sistema para auditoria';


-- ============================
-- Push Subscriptions (Web Push)
-- ============================
CREATE TABLE IF NOT EXISTS push_subscriptions (
  id SERIAL PRIMARY KEY,
  "userId" INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  "tenantId" INTEGER,
  endpoint TEXT NOT NULL UNIQUE,
  p256dh TEXT NOT NULL,
  auth TEXT NOT NULL,
  "userAgent" TEXT,
  "createdAt" TIMESTAMP NOT NULL DEFAULT NOW(),
  "updatedAt" TIMESTAMP NOT NULL DEFAULT NOW()
);

-- =========================
-- Job Queue (DB-based)
-- =========================
DO $$ BEGIN
  CREATE TYPE job_status AS ENUM ('queued', 'processing', 'done', 'failed');
EXCEPTION
  WHEN duplicate_object THEN null;
END $$;

CREATE TABLE IF NOT EXISTS job_queue (
  id SERIAL PRIMARY KEY,
  type VARCHAR(80) NOT NULL,
  status job_status NOT NULL DEFAULT 'queued',
  dedupe_key VARCHAR(200) UNIQUE,
  payload TEXT NOT NULL,
  run_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  locked_at TIMESTAMPTZ,
  attempts INT NOT NULL DEFAULT 0,
  last_error TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS job_queue_status_run_at_idx
  ON job_queue (status, run_at);

CREATE INDEX IF NOT EXISTS idx_push_subscriptions_user ON push_subscriptions("userId");
CREATE INDEX IF NOT EXISTS idx_push_subscriptions_tenant_user ON push_subscriptions("tenantId", "userId");

-- Idempotência: evitar deliveries duplicados
CREATE UNIQUE INDEX IF NOT EXISTS uniq_deliveries_tenant_notification_user ON deliveries("tenantId","notificationId","userId");


CREATE TABLE IF NOT EXISTS resellers (
  id SERIAL PRIMARY KEY,
  name VARCHAR(255) NOT NULL,
  slug VARCHAR(100) NOT NULL UNIQUE,
  "userId" INTEGER NOT NULL UNIQUE,
  status VARCHAR(32) NOT NULL DEFAULT 'active',
  "brandName" VARCHAR(255),
  "brandLogoUrl" VARCHAR(500),
  "brandPrimaryColor" VARCHAR(32),
  "supportPhone" VARCHAR(64),
  "pixKey" VARCHAR(255),
  "mercadoPagoLink" VARCHAR(500),
  "createdAt" TIMESTAMP NOT NULL DEFAULT NOW(),
  "updatedAt" TIMESTAMP NOT NULL DEFAULT NOW()
);

ALTER TABLE tenants ADD COLUMN IF NOT EXISTS "resellerId" INTEGER;

-- ============================
-- Captura de diagnóstico sob demanda (retenção de 7 dias)
-- ============================
CREATE TABLE IF NOT EXISTS diagnostic_captures (
  id SERIAL PRIMARY KEY,
  "tenantId" INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
  "userId" INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  "requestedByUserId" INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  status VARCHAR(20) NOT NULL DEFAULT 'recording',
  "startedAt" TIMESTAMP NOT NULL DEFAULT NOW(),
  "stoppedAt" TIMESTAMP,
  "expiresAt" TIMESTAMP NOT NULL,
  "createdAt" TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS diagnostic_capture_events (
  id SERIAL PRIMARY KEY,
  "captureId" INTEGER NOT NULL REFERENCES diagnostic_captures(id) ON DELETE CASCADE,
  "tenantId" INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
  "userId" INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  "installationId" VARCHAR(100) NOT NULL,
  "clientEventId" VARCHAR(100) NOT NULL,
  "eventAt" TIMESTAMP NOT NULL,
  "receivedAt" TIMESTAMP NOT NULL DEFAULT NOW(),
  level VARCHAR(20) NOT NULL,
  source VARCHAR(100) NOT NULL,
  message TEXT NOT NULL,
  details JSON,
  path TEXT
);

CREATE INDEX IF NOT EXISTS idx_diagnostic_captures_tenant_user
  ON diagnostic_captures("tenantId", "userId");
CREATE INDEX IF NOT EXISTS idx_diagnostic_captures_expires
  ON diagnostic_captures("expiresAt");
CREATE INDEX IF NOT EXISTS idx_diagnostic_events_capture
  ON diagnostic_capture_events("captureId", "eventAt");
CREATE UNIQUE INDEX IF NOT EXISTS uniq_diagnostic_client_event
  ON diagnostic_capture_events("captureId", "installationId", "clientEventId");

-- Persistent session storage (additive).
CREATE TABLE IF NOT EXISTS auth_sessions (
  id uuid PRIMARY KEY,
  user_id integer NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz NOT NULL,
  revoked_at timestamptz
);
CREATE INDEX IF NOT EXISTS auth_sessions_user_idx ON auth_sessions(user_id);
CREATE INDEX IF NOT EXISTS auth_sessions_expiry_idx ON auth_sessions(expires_at);

CREATE TABLE IF NOT EXISTS native_refresh_tokens (
  token_hash varchar(64) PRIMARY KEY,
  session_id uuid NOT NULL REFERENCES auth_sessions(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  consumed_at timestamptz
);
CREATE INDEX IF NOT EXISTS native_refresh_tokens_session_idx ON native_refresh_tokens(session_id);


-- Existing enum types may predate these values.
ALTER TYPE role ADD VALUE IF NOT EXISTS 'reseller';
ALTER TYPE "deliveryStatus" ADD VALUE IF NOT EXISTS 'read';

-- Persistent rate limit counters, matching ensureSchema.
CREATE TABLE IF NOT EXISTS rate_limits (
  "key" text PRIMARY KEY,
  "count" integer NOT NULL DEFAULT 0,
  "resetAt" timestamp NOT NULL,
  "updatedAt" timestamp NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_rate_limits_resetAt ON rate_limits("resetAt");

CREATE TABLE IF NOT EXISTS native_device_challenges (
  id uuid PRIMARY KEY,
  user_id integer NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  expires_at timestamptz NOT NULL,
  consumed_at timestamptz
);
CREATE INDEX IF NOT EXISTS native_device_challenges_expiry_idx ON native_device_challenges(expires_at);

ALTER TABLE native_refresh_tokens ADD COLUMN IF NOT EXISTS device_hash varchar(64);

-- Native session-bound registration, independent from Web Push.
CREATE TABLE IF NOT EXISTS native_installations (
  id uuid PRIMARY KEY,
  session_id uuid NOT NULL UNIQUE REFERENCES auth_sessions(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  revoked_at timestamptz
);

-- Encrypted Android FCM routing credentials; no delivery enabled.
CREATE TABLE IF NOT EXISTS native_fcm_tokens (
  installation_id uuid PRIMARY KEY REFERENCES native_installations(id) ON DELETE CASCADE,
  token_hash varchar(64) NOT NULL UNIQUE,
  encrypted_token text NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now()
);

-- Legacy credentials are not silently assigned to a tenant.
ALTER TABLE native_fcm_tokens ADD COLUMN IF NOT EXISTS tenant_id integer;

-- Coleção pessoal de figurinhas (sincronizada entre PWA e Android, isolada por usuário e tenant).
CREATE TABLE IF NOT EXISTS "personal_stickers" (
  "id" SERIAL PRIMARY KEY,
  "tenantId" integer NOT NULL REFERENCES "tenants"("id") ON DELETE CASCADE,
  "userId" integer NOT NULL REFERENCES "users"("id") ON DELETE CASCADE,
  "fileId" integer NOT NULL REFERENCES "files"("id") ON DELETE CASCADE,
  "name" varchar(120) NOT NULL,
  "category" varchar(60) NOT NULL DEFAULT 'geral',
  "fileKey" varchar(500) NOT NULL,
  "mimeType" varchar(64) NOT NULL DEFAULT 'image/png',
  "width" integer NOT NULL DEFAULT 512,
  "height" integer NOT NULL DEFAULT 512,
  "fileSize" integer NOT NULL DEFAULT 0,
  "hasTransparency" boolean NOT NULL DEFAULT true,
  "sourcePlatform" varchar(24) NOT NULL DEFAULT 'pwa',
  "createdAt" timestamp NOT NULL DEFAULT NOW(),
  "updatedAt" timestamp NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_personal_stickers_owner ON personal_stickers("tenantId", "userId", "createdAt");
CREATE INDEX IF NOT EXISTS idx_personal_stickers_file ON personal_stickers("fileId");
