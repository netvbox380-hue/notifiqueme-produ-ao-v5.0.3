-- Confirmação manual de assinatura para o módulo Indique e Ganhe.
-- Migração aditiva: não altera referral_invites nem payments existentes.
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
CREATE UNIQUE INDEX IF NOT EXISTS uq_referral_subscription_invite ON referral_subscription_confirmations("referralInviteId");
CREATE INDEX IF NOT EXISTS idx_referral_subscription_scope ON referral_subscription_confirmations("tenantId", "adminId");
CREATE INDEX IF NOT EXISTS idx_referral_subscription_user ON referral_subscription_confirmations("invitedUserId");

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
CREATE INDEX IF NOT EXISTS idx_referral_subscription_events_invite ON referral_subscription_events("referralInviteId", "createdAt");
CREATE INDEX IF NOT EXISTS idx_referral_subscription_events_scope ON referral_subscription_events("tenantId", "adminId", "createdAt");
