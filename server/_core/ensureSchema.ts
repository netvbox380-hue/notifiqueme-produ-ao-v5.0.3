import { sql } from "drizzle-orm";
import type { PostgresJsDatabase } from "drizzle-orm/postgres-js";

export async function ensureSchema(db: PostgresJsDatabase<any>) {
  // Additive session storage; authentication remains unchanged in B1.
  await db.execute(sql`CREATE TABLE IF NOT EXISTS auth_sessions (
  id uuid PRIMARY KEY,
  user_id integer NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz NOT NULL,
  revoked_at timestamptz
);`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS auth_sessions_user_idx ON auth_sessions(user_id);`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS auth_sessions_expiry_idx ON auth_sessions(expires_at);`);
  await db.execute(sql`CREATE TABLE IF NOT EXISTS native_refresh_tokens (
  token_hash varchar(64) PRIMARY KEY,
  session_id uuid NOT NULL REFERENCES auth_sessions(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  consumed_at timestamptz
);
`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS native_refresh_tokens_session_idx ON native_refresh_tokens(session_id);`);

  await db.execute(sql`CREATE TABLE IF NOT EXISTS native_refresh_recoveries (
  recovery_key varchar(64) PRIMARY KEY,
  session_id uuid NOT NULL REFERENCES auth_sessions(id) ON DELETE CASCADE,
  user_id integer NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  next_token_hash varchar(64) NOT NULL,
  sealed_token text NOT NULL,
  expires_at timestamptz NOT NULL
);`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS native_refresh_recoveries_session_idx ON native_refresh_recoveries(session_id);`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS native_refresh_recoveries_user_idx ON native_refresh_recoveries(user_id);`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS native_refresh_recoveries_expiry_idx ON native_refresh_recoveries(expires_at);`);


  await db.execute(sql`CREATE TABLE IF NOT EXISTS native_device_challenges (
  id uuid PRIMARY KEY,
  user_id integer NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  expires_at timestamptz NOT NULL,
  consumed_at timestamptz
);`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS native_device_challenges_expiry_idx ON native_device_challenges(expires_at);`);

  await db.execute(sql`ALTER TABLE native_refresh_tokens ADD COLUMN IF NOT EXISTS device_hash varchar(64);`);

  await db.execute(sql`CREATE TABLE IF NOT EXISTS native_installations (
  id uuid PRIMARY KEY,
  session_id uuid NOT NULL UNIQUE REFERENCES auth_sessions(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  revoked_at timestamptz
);`);

  await db.execute(sql`CREATE TABLE IF NOT EXISTS native_fcm_tokens (
  installation_id uuid PRIMARY KEY REFERENCES native_installations(id) ON DELETE CASCADE,
  token_hash varchar(64) NOT NULL UNIQUE,
  encrypted_token text NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now()
);`);

  await db.execute(sql`ALTER TABLE native_fcm_tokens ADD COLUMN IF NOT EXISTS tenant_id integer;`);

  // Adiciona colunas sem quebrar dados
  await db.execute(sql`
    ALTER TABLE IF EXISTS users
      ADD COLUMN IF NOT EXISTS "createdByAdminId" integer;
  `);

  // Login com usuário + senha (hash). Não apaga dados.
  await db.execute(sql`
    ALTER TABLE IF EXISTS users
      ADD COLUMN IF NOT EXISTS "passwordHash" text,
      ADD COLUMN IF NOT EXISTS "announcementEnabled" boolean NOT NULL DEFAULT false,
      ADD COLUMN IF NOT EXISTS "announcementBody" text;
  `);

  await db.execute(sql`
    ALTER TABLE IF EXISTS groups
      ADD COLUMN IF NOT EXISTS "createdByAdminId" integer;
  `);

  await db.execute(sql`
    ALTER TABLE IF EXISTS deliveries
      ADD COLUMN IF NOT EXISTS "feedback" text,
      ADD COLUMN IF NOT EXISTS "feedbackAt" timestamp;
  `);

  // Índices básicos (performance/isolamento)
  await db.execute(
    sql`CREATE INDEX IF NOT EXISTS idx_users_tenant_createdBy ON users("tenantId","createdByAdminId");`
  );
  await db.execute(
    sql`CREATE INDEX IF NOT EXISTS idx_groups_tenant_createdBy ON groups("tenantId","createdByAdminId");`
  );
  await db.execute(
    sql`CREATE INDEX IF NOT EXISTS idx_deliveries_user ON deliveries("userId","notificationId");`
  );
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_notifications_tenant_createdby ON notifications("tenantId", "createdBy", "createdAt");`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_schedules_tenant_createdby ON schedules("tenantId", "createdBy", id);`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_files_tenant_uploadedby ON files("tenantId", "uploadedBy", id);`);

  // Inert lifecycle foundation: no backfill, no cleanup, no change to existing file routes.
  await db.execute(sql`CREATE TABLE IF NOT EXISTS file_upload_lifecycle (
  file_id integer PRIMARY KEY REFERENCES files(id) ON DELETE CASCADE,
  state varchar(24) NOT NULL DEFAULT 'PENDING',
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz NOT NULL,
  confirmed_at timestamptz,
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT file_upload_lifecycle_state_check CHECK (state IN ('PENDING', 'CONFIRMED', 'REJECTED', 'EXPIRED', 'CLEANUP_PENDING', 'DELETED')),
  CONSTRAINT file_upload_lifecycle_expiry_check CHECK (expires_at > created_at),
  CONSTRAINT file_upload_lifecycle_confirmation_check CHECK (state <> 'CONFIRMED' OR confirmed_at IS NOT NULL)
);`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_file_upload_lifecycle_state_expiry ON file_upload_lifecycle(state, expires_at);`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_logs_tenant_createdby ON logs("tenantId", "createdByAdminId", "createdAt");`);

  await db.execute(sql`
    ALTER TABLE IF EXISTS tenants
      ADD COLUMN IF NOT EXISTS "brandName" varchar(255),
      ADD COLUMN IF NOT EXISTS "brandLogoUrl" varchar(500),
      ADD COLUMN IF NOT EXISTS "brandPrimaryColor" varchar(32),
      ADD COLUMN IF NOT EXISTS "supportPhone" varchar(64),
      ADD COLUMN IF NOT EXISTS "pixKey" varchar(255),
      ADD COLUMN IF NOT EXISTS "mercadoPagoLink" varchar(500),
      ADD COLUMN IF NOT EXISTS "resellerId" integer;
  `);

  await db.execute(sql`
    ALTER TABLE IF EXISTS notifications
      ADD COLUMN IF NOT EXISTS "scheduleId" integer;
  `);

  await db.execute(sql`
    ALTER TABLE IF EXISTS push_subscriptions
      ADD COLUMN IF NOT EXISTS "tenantId" integer;
  `);
  await db.execute(sql`
    UPDATE push_subscriptions ps SET "tenantId" = u."tenantId"
    FROM users u WHERE ps."userId" = u.id AND ps."tenantId" IS NULL;
  `);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_push_subscriptions_tenant_user ON push_subscriptions("tenantId", "userId");`);



  // Garante novos valores do enum recurrence para bancos antigos
  await db.execute(sql`
    DO $$
    BEGIN
      ALTER TYPE recurrence ADD VALUE IF NOT EXISTS 'hourly';
      ALTER TYPE recurrence ADD VALUE IF NOT EXISTS 'yearly';
    EXCEPTION
      WHEN duplicate_object THEN NULL;
    END
    $$;
  `);

  await db.execute(sql`
    ALTER TABLE IF EXISTS schedules
      ADD COLUMN IF NOT EXISTS "lastExecutedAt" timestamp,
      ADD COLUMN IF NOT EXISTS "lastRunAt" timestamp,
      ADD COLUMN IF NOT EXISTS "lastRunStatus" varchar(24),
      ADD COLUMN IF NOT EXISTS "lastRunMessage" text,
      ADD COLUMN IF NOT EXISTS "lastNotificationId" integer,
      ADD COLUMN IF NOT EXISTS "lastTargetCount" integer DEFAULT 0,
      ADD COLUMN IF NOT EXISTS "lastSuccessCount" integer DEFAULT 0,
      ADD COLUMN IF NOT EXISTS "lastFailureCount" integer DEFAULT 0;
  `);

  // Reações configuráveis por segmento
  await db.execute(sql`
    ALTER TABLE IF EXISTS notifications
      ADD COLUMN IF NOT EXISTS "feedbackSegment" varchar(80) NOT NULL DEFAULT 'generic',
      ADD COLUMN IF NOT EXISTS "feedbackOptions" json DEFAULT '[]'::json;
  `);

  await db.execute(sql`
    ALTER TABLE IF EXISTS schedules
      ADD COLUMN IF NOT EXISTS "feedbackSegment" varchar(80) NOT NULL DEFAULT 'generic',
      ADD COLUMN IF NOT EXISTS "feedbackOptions" json DEFAULT '[]'::json;
  `);

  await db.execute(sql`
    ALTER TABLE IF EXISTS deliveries
      ALTER COLUMN "feedback" TYPE text USING "feedback"::text;
  `);

  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "feedback_presets" (
      "id" SERIAL PRIMARY KEY,
      "tenantId" integer REFERENCES "tenants"("id") ON DELETE CASCADE,
      "segment" varchar(80) NOT NULL DEFAULT 'generic',
      "key" varchar(80) NOT NULL,
      "label" varchar(120) NOT NULL,
      "emoji" varchar(16) NOT NULL DEFAULT '💬',
      "order" integer NOT NULL DEFAULT 0,
      "active" boolean NOT NULL DEFAULT true,
      "createdByUserId" integer REFERENCES "users"("id") ON DELETE SET NULL,
      "createdAt" timestamp NOT NULL DEFAULT NOW(),
      "updatedAt" timestamp NOT NULL DEFAULT NOW()
    );
  `);
  // Isolamento por admin: dois admins do mesmo tenant podem ter presets com
  // a mesma chave sem colidir entre si. Remover os dois nomes legados já usados
  // em versões anteriores; o nome sem sufixo é o encontrado no banco de produção.
  await db.execute(sql`DROP INDEX IF EXISTS uniq_feedback_preset_tenant_segment_key;`);
  await db.execute(sql`DROP INDEX IF EXISTS uniq_feedback_preset_tenant_segment_key_expr;`);
  await db.execute(sql`CREATE UNIQUE INDEX IF NOT EXISTS uniq_feedback_preset_global_segment_key ON feedback_presets(segment, key) WHERE "tenantId" IS NULL;`);
  await db.execute(sql`CREATE UNIQUE INDEX IF NOT EXISTS uniq_feedback_preset_admin_segment_key ON feedback_presets("tenantId", "createdByUserId", segment, key) WHERE "tenantId" IS NOT NULL AND "createdByUserId" IS NOT NULL;`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_feedback_preset_segment ON feedback_presets(segment, active, "order");`);

  await db.execute(sql`ALTER TYPE "deliveryStatus" ADD VALUE IF NOT EXISTS 'read';`);

  // Garante valor do enum role para bancos antigos
  await db.execute(sql`
    DO $$
    BEGIN
      ALTER TYPE role ADD VALUE IF NOT EXISTS 'reseller';
    EXCEPTION
      WHEN duplicate_object THEN NULL;
    END
    $$;
  `);

  // Tabela de revendas para bancos antigos
  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "resellers" (
      "id" SERIAL PRIMARY KEY,
      "name" varchar(255) NOT NULL,
      "slug" varchar(120) NOT NULL UNIQUE,
      "userId" integer NOT NULL UNIQUE REFERENCES "users"("id") ON DELETE CASCADE,
      "status" "status" NOT NULL DEFAULT 'active',
      "createdAt" timestamp DEFAULT NOW() NOT NULL,
      "updatedAt" timestamp DEFAULT NOW() NOT NULL
    );
  `);
  await db.execute(sql`
    ALTER TABLE IF EXISTS "resellers"
      ADD COLUMN IF NOT EXISTS "status" "status" NOT NULL DEFAULT 'active';
  `);



  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "rate_limits" (
      "key" text PRIMARY KEY,
      "count" integer NOT NULL DEFAULT 0,
      "resetAt" timestamp NOT NULL,
      "updatedAt" timestamp NOT NULL DEFAULT NOW()
    );
  `);

  await db.execute(
    sql`CREATE INDEX IF NOT EXISTS idx_rate_limits_resetAt ON rate_limits("resetAt");`
  );

  // Índices auxiliares
  await db.execute(
    sql`CREATE INDEX IF NOT EXISTS idx_tenants_resellerId ON tenants("resellerId");`
  );
  await db.execute(
    sql`CREATE INDEX IF NOT EXISTS idx_resellers_userId ON resellers("userId");`
  );
  await db.execute(
    sql`CREATE INDEX IF NOT EXISTS idx_resellers_slug ON resellers("slug");`
  );


  // Segurança de administradores e dispositivos confiáveis
  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "admin_security" (
      "userId" integer PRIMARY KEY REFERENCES "users"("id") ON DELETE CASCADE,
      "authorizationKeyHash" text NOT NULL,
      "keyCreatedAt" timestamp NOT NULL DEFAULT NOW(),
      "failedAttempts" integer NOT NULL DEFAULT 0,
      "lockedUntil" timestamp,
      "updatedAt" timestamp NOT NULL DEFAULT NOW()
    );
  `);
  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "trusted_devices" (
      "id" SERIAL PRIMARY KEY,
      "userId" integer NOT NULL REFERENCES "users"("id") ON DELETE CASCADE,
      "tokenHash" text NOT NULL UNIQUE,
      "deviceName" varchar(160),
      "userAgent" text,
      "ipAddress" varchar(64),
      "createdAt" timestamp NOT NULL DEFAULT NOW(),
      "lastSeenAt" timestamp NOT NULL DEFAULT NOW(),
      "revokedAt" timestamp
    );
  `);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_trusted_devices_user ON trusted_devices("userId");`);
  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "security_events" (
      "id" SERIAL PRIMARY KEY,
      "userId" integer REFERENCES "users"("id") ON DELETE SET NULL,
      "eventType" varchar(80) NOT NULL,
      "ipAddress" varchar(64),
      "userAgent" text,
      "metadata" json DEFAULT '{}'::json,
      "createdAt" timestamp NOT NULL DEFAULT NOW()
    );
  `);

  await db.execute(sql`ALTER TABLE "tenants" ADD COLUMN IF NOT EXISTS "brandLogoFileKey" varchar(500);`);
  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "admin_marketing_segments" (
      "id" SERIAL PRIMARY KEY,
      "userId" integer NOT NULL REFERENCES "users"("id") ON DELETE CASCADE,
      "segment" varchar(80) NOT NULL,
      "createdAt" timestamp NOT NULL DEFAULT NOW(),
      UNIQUE("userId", "segment")
    );
  `);
  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "marketing_templates" (
      "id" SERIAL PRIMARY KEY,
      "tenantId" integer REFERENCES "tenants"("id") ON DELETE CASCADE,
      "createdByUserId" integer NOT NULL REFERENCES "users"("id") ON DELETE CASCADE,
      "scope" varchar(20) NOT NULL,
      "segment" varchar(80) NOT NULL DEFAULT 'generic',
      "category" varchar(80),
      "title" varchar(180) NOT NULL,
      "body" text NOT NULL,
      "active" boolean NOT NULL DEFAULT true,
      "createdAt" timestamp NOT NULL DEFAULT NOW(),
      "updatedAt" timestamp NOT NULL DEFAULT NOW()
    );
  `);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_marketing_templates_tenant ON marketing_templates("tenantId", "scope");`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_marketing_templates_segment ON marketing_templates("segment", "active");`);

  // Assinaturas, pagamentos e carteira de créditos extras
  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "subscriptions" (
      "id" SERIAL PRIMARY KEY,
      "tenantId" integer NOT NULL UNIQUE REFERENCES "tenants"("id") ON DELETE CASCADE,
      "plan" plan NOT NULL,
      "status" varchar(32) NOT NULL DEFAULT 'pending',
      "provider" varchar(32) NOT NULL DEFAULT 'mercado_pago',
      "providerSubscriptionId" varchar(160),
      "currentPeriodStart" timestamp,
      "currentPeriodEnd" timestamp,
      "nextBillingAt" timestamp,
      "canceledAt" timestamp,
      "createdAt" timestamp NOT NULL DEFAULT NOW(),
      "updatedAt" timestamp NOT NULL DEFAULT NOW()
    );
  `);
  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "payments" (
      "id" SERIAL PRIMARY KEY,
      "tenantId" integer NOT NULL REFERENCES "tenants"("id") ON DELETE CASCADE,
      "userId" integer REFERENCES "users"("id") ON DELETE SET NULL,
      "kind" varchar(32) NOT NULL,
      "plan" plan,
      "creditPackId" varchar(64),
      "amountCents" integer NOT NULL,
      "currency" varchar(8) NOT NULL DEFAULT 'BRL',
      "status" varchar(32) NOT NULL DEFAULT 'pending',
      "provider" varchar(32) NOT NULL DEFAULT 'mercado_pago',
      "providerPaymentId" varchar(160) UNIQUE,
      "externalReference" varchar(160) NOT NULL UNIQUE,
      "checkoutUrl" text,
      "paidAt" timestamp,
      "rawPayload" json DEFAULT '{}'::json,
      "createdAt" timestamp NOT NULL DEFAULT NOW(),
      "updatedAt" timestamp NOT NULL DEFAULT NOW()
    );
  `);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_payments_tenant ON payments("tenantId", "createdAt");`);
  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "credit_wallets" (
      "tenantId" integer PRIMARY KEY REFERENCES "tenants"("id") ON DELETE CASCADE,
      "balance" integer NOT NULL DEFAULT 0,
      "updatedAt" timestamp NOT NULL DEFAULT NOW()
    );
  `);
  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "credit_transactions" (
      "id" SERIAL PRIMARY KEY,
      "tenantId" integer NOT NULL REFERENCES "tenants"("id") ON DELETE CASCADE,
      "type" varchar(32) NOT NULL,
      "amount" integer NOT NULL,
      "balanceAfter" integer NOT NULL,
      "paymentId" integer REFERENCES "payments"("id") ON DELETE SET NULL,
      "description" text,
      "createdAt" timestamp NOT NULL DEFAULT NOW()
    );
  `);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_credit_transactions_tenant ON credit_transactions("tenantId", "createdAt");`);
  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "payment_webhook_events" (
      "id" SERIAL PRIMARY KEY,
      "provider" varchar(32) NOT NULL,
      "eventId" varchar(180) NOT NULL UNIQUE,
      "eventType" varchar(80),
      "payload" json DEFAULT '{}'::json,
      "processedAt" timestamp NOT NULL DEFAULT NOW()
    );
  `);

  // Indique e Ganhe: convites seguros e vinculados ao tenant/admin de origem.
  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "referral_invites" (
      id SERIAL PRIMARY KEY,
      "tenantId" integer NOT NULL REFERENCES "tenants"(id) ON DELETE CASCADE,
      "adminId" integer NOT NULL REFERENCES "users"(id) ON DELETE CASCADE,
      "inviterUserId" integer NOT NULL REFERENCES "users"(id) ON DELETE CASCADE,
      "invitedUserId" integer REFERENCES "users"(id) ON DELETE SET NULL,
      "tokenHash" varchar(64) NOT NULL UNIQUE,
      "recipientName" varchar(255),
      "recipientEmail" varchar(320),
      "recipientPhone" varchar(64),
      status varchar(24) NOT NULL DEFAULT 'pending',
      "openedAt" timestamp,
      "acceptedAt" timestamp,
      "expiresAt" timestamp NOT NULL,
      "revokedAt" timestamp,
      "createdAt" timestamp NOT NULL DEFAULT NOW(),
      "updatedAt" timestamp NOT NULL DEFAULT NOW()
    );
  `);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_referral_tenant_admin ON referral_invites("tenantId", "adminId");`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_referral_inviter ON referral_invites("inviterUserId");`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_referral_status ON referral_invites(status, "expiresAt");`);

  // Confirmações manuais de assinatura e histórico de auditoria das indicações.
  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "referral_subscription_confirmations" (
      "id" SERIAL PRIMARY KEY,
      "referralInviteId" integer NOT NULL REFERENCES "referral_invites"("id") ON DELETE CASCADE,
      "tenantId" integer NOT NULL REFERENCES "tenants"("id") ON DELETE CASCADE,
      "adminId" integer NOT NULL REFERENCES "users"("id") ON DELETE CASCADE,
      "invitedUserId" integer NOT NULL REFERENCES "users"("id") ON DELETE CASCADE,
      "source" varchar(24) NOT NULL DEFAULT 'manual',
      "paymentMethod" varchar(24) NOT NULL DEFAULT 'pix',
      "amountCents" integer,
      "currency" varchar(8) NOT NULL DEFAULT 'BRL',
      "note" text,
      "confirmedAt" timestamp NOT NULL DEFAULT NOW(),
      "confirmedByAdminId" integer NOT NULL REFERENCES "users"("id") ON DELETE RESTRICT,
      "canceledAt" timestamp,
      "canceledByAdminId" integer REFERENCES "users"("id") ON DELETE SET NULL,
      "cancelReason" text,
      "rewardStatus" varchar(24) NOT NULL DEFAULT 'pending',
      "rewardUpdatedAt" timestamp,
      "rewardUpdatedByAdminId" integer REFERENCES "users"("id") ON DELETE SET NULL,
      "createdAt" timestamp NOT NULL DEFAULT NOW(),
      "updatedAt" timestamp NOT NULL DEFAULT NOW()
    );
  `);
  await db.execute(sql`CREATE UNIQUE INDEX IF NOT EXISTS uq_referral_subscription_invite ON referral_subscription_confirmations("referralInviteId");`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_referral_subscription_scope ON referral_subscription_confirmations("tenantId", "adminId");`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_referral_subscription_user ON referral_subscription_confirmations("invitedUserId");`);

  await db.execute(sql`
    CREATE TABLE IF NOT EXISTS "referral_subscription_events" (
      "id" SERIAL PRIMARY KEY,
      "confirmationId" integer REFERENCES "referral_subscription_confirmations"("id") ON DELETE SET NULL,
      "referralInviteId" integer NOT NULL REFERENCES "referral_invites"("id") ON DELETE CASCADE,
      "tenantId" integer NOT NULL REFERENCES "tenants"("id") ON DELETE CASCADE,
      "adminId" integer NOT NULL REFERENCES "users"("id") ON DELETE CASCADE,
      "actorAdminId" integer NOT NULL REFERENCES "users"("id") ON DELETE RESTRICT,
      "eventType" varchar(40) NOT NULL,
      "metadata" json DEFAULT '{}'::json,
      "createdAt" timestamp NOT NULL DEFAULT NOW()
    );
  `);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_referral_subscription_events_invite ON referral_subscription_events("referralInviteId", "createdAt");`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_referral_subscription_events_scope ON referral_subscription_events("tenantId", "adminId", "createdAt");`);

  // Coleção pessoal de figurinhas (sincronizada entre PWA e Android, isolada por usuário e tenant).
  await db.execute(sql`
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
  `);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_personal_stickers_owner ON personal_stickers("tenantId", "userId", "createdAt");`);
  await db.execute(sql`CREATE INDEX IF NOT EXISTS idx_personal_stickers_file ON personal_stickers("fileId");`);

  // Widen users.openId to match email login validation (up to 128 chars). Additive and safe.
  await db.execute(sql`
    DO $$
    BEGIN
      IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'users'
          AND column_name = 'openId'
          AND character_maximum_length < 128
      ) THEN
        ALTER TABLE users ALTER COLUMN "openId" TYPE varchar(128);
      END IF;
    END $$;
  `);

}