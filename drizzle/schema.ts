import {
  integer,
  serial,
  pgEnum,
  pgTable,
  text,
  timestamp,
  varchar,
  boolean,
  json,
  index,
  uniqueIndex,
  uuid,
} from "drizzle-orm/pg-core";

// Enums (tipos Postgres)
const statusEnum = pgEnum("status", ["active", "suspended", "expired"]);
const planEnum = pgEnum("plan", ["basic", "pro", "enterprise"]);
const roleEnum = pgEnum("role", ["user", "admin", "reseller", "owner"]);
const priorityEnum = pgEnum("priority", ["normal", "important", "urgent"]);
const targetTypeEnum = pgEnum("targetType", ["all", "users", "groups"]);
const recurrenceEnum = pgEnum("recurrence", ["none", "hourly", "daily", "weekly", "monthly", "yearly"]);

// ✅ ATUALIZADO: adiciona "read" (visualizado)
const deliveryStatusEnum = pgEnum("deliveryStatus", [
  "sent",
  "delivered",
  "read",
  "failed",
]);

// ✅ Feedback (expandido)
const feedbackEnum = pgEnum("deliveryFeedback", [
  "liked",
  "disliked",
  "renew",
  "no_renew",
  "problem",
]);

/**
 * Tabela de Tenants (Clientes/Empresas)
 */
export const tenants = pgTable("tenants", {
  id: serial("id").primaryKey(),
  name: varchar("name", { length: 255 }).notNull(),
  slug: varchar("slug", { length: 100 }).notNull().unique(),
  ownerId: integer("ownerId"),
  resellerId: integer("resellerId"),

  status: statusEnum("status").notNull().default("active"),
  plan: planEnum("plan").notNull().default("basic"),

  subscriptionExpiresAt: timestamp("subscriptionExpiresAt"),
  brandName: varchar("brandName", { length: 255 }),
  brandLogoUrl: varchar("brandLogoUrl", { length: 500 }),
  brandLogoFileKey: varchar("brandLogoFileKey", { length: 500 }),
  brandPrimaryColor: varchar("brandPrimaryColor", { length: 32 }),
  supportPhone: varchar("supportPhone", { length: 64 }),
  pixKey: varchar("pixKey", { length: 255 }),
  mercadoPagoLink: varchar("mercadoPagoLink", { length: 500 }),
  createdAt: timestamp("createdAt").defaultNow().notNull(),
  updatedAt: timestamp("updatedAt").defaultNow().notNull(),
});

export type Tenant = typeof tenants.$inferSelect;
export type InsertTenant = typeof tenants.$inferInsert;

/**
 * Daily credit usage per tenant (credits = deliveries)
 * - One row per tenant per day (UTC date string)
 */
export const tenantDailyUsage = pgTable(
  "tenant_daily_usage",
  {
    id: serial("id").primaryKey(),
    tenantId: integer("tenantId")
      .notNull()
      .references(() => tenants.id, { onDelete: "cascade" }),
    day: varchar("day", { length: 10 }).notNull(), // YYYY-MM-DD (UTC)
    creditsUsed: integer("creditsUsed").notNull().default(0),
    updatedAt: timestamp("updatedAt").defaultNow().notNull(),
  },
  (t) => ({
    uniqTenantDay: uniqueIndex("uniq_tenant_daily_usage_tenant_day").on(t.tenantId, t.day),
    idxTenantDay: index("idx_tenant_daily_usage_day").on(t.day),
  })
);

export type TenantDailyUsage = typeof tenantDailyUsage.$inferSelect;
export type InsertTenantDailyUsage = typeof tenantDailyUsage.$inferInsert;



export const resellers = pgTable("resellers", {
  id: serial("id").primaryKey(),
  name: varchar("name", { length: 255 }).notNull(),
  slug: varchar("slug", { length: 100 }).notNull().unique(),
  userId: integer("userId").notNull().unique(),
  status: statusEnum("status").notNull().default("active"),
  brandName: varchar("brandName", { length: 255 }),
  brandLogoUrl: varchar("brandLogoUrl", { length: 500 }),
  brandPrimaryColor: varchar("brandPrimaryColor", { length: 32 }),
  supportPhone: varchar("supportPhone", { length: 64 }),
  pixKey: varchar("pixKey", { length: 255 }),
  mercadoPagoLink: varchar("mercadoPagoLink", { length: 500 }),
  createdAt: timestamp("createdAt").defaultNow().notNull(),
  updatedAt: timestamp("updatedAt").defaultNow().notNull(),
});

export type Reseller = typeof resellers.$inferSelect;
export type InsertReseller = typeof resellers.$inferInsert;


/**
 * Users
 * - Owner: role=owner, tenantId=null
 * - Admin: role=admin, tenantId=..., createdByAdminId=null
 * - User comum: role=user, tenantId=..., createdByAdminId=<admin.id>
 */
export const users = pgTable(
  "users",
  {
    id: serial("id").primaryKey(),
    tenantId: integer("tenantId"),
    createdByAdminId: integer("createdByAdminId"),

    openId: varchar("openId", { length: 128 }).notNull().unique(),
    name: text("name"),
    email: varchar("email", { length: 320 }),
    loginMethod: varchar("loginMethod", { length: 64 }),

    passwordHash: text("passwordHash"),

    role: roleEnum("role").notNull().default("user"),

    // ✅ Card informativo persistente e personalizado por usuário final
    // (ex: "Troque o óleo em 12/07/2027"), editado pelo admin na tela de
    // Usuários e exibido só pra esse usuário específico.
    announcementEnabled: boolean("announcementEnabled").notNull().default(false),
    announcementBody: text("announcementBody"),

    createdAt: timestamp("createdAt").defaultNow().notNull(),
    updatedAt: timestamp("updatedAt").defaultNow().notNull(),
    lastSignedIn: timestamp("lastSignedIn").defaultNow().notNull(),
  },
  (t) => ({
    idxUsersTenantCreatedBy: index("idx_users_tenant_createdby").on(
      t.tenantId,
      t.createdByAdminId
    ),
  })
);

export type User = typeof users.$inferSelect;
export type InsertUser = typeof users.$inferInsert;

// Persistent session identity; no raw credentials are stored.
export const authSessions = pgTable("auth_sessions", {
  id: uuid("id").primaryKey(),
  userId: integer("user_id").notNull().references(() => users.id, { onDelete: "cascade" }),
  createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  expiresAt: timestamp("expires_at", { withTimezone: true }).notNull(),
  revokedAt: timestamp("revoked_at", { withTimezone: true }),
}, (t) => ({
  userIdx: index("auth_sessions_user_idx").on(t.userId),
  expiryIdx: index("auth_sessions_expiry_idx").on(t.expiresAt),
}));

export const nativeDeviceChallenges = pgTable("native_device_challenges", {
  id: uuid("id").primaryKey(),
  userId: integer("user_id").notNull().references(() => users.id, { onDelete: "cascade" }),
  expiresAt: timestamp("expires_at", { withTimezone: true }).notNull(),
  consumedAt: timestamp("consumed_at", { withTimezone: true }),
}, (t) => ({ expiryIdx: index("native_device_challenges_expiry_idx").on(t.expiresAt) }));

// Native refresh credentials: store only hashes; parent session controls expiration and revocation.
export const nativeRefreshTokens = pgTable("native_refresh_tokens", {
  tokenHash: varchar("token_hash", { length: 64 }).primaryKey(),
  sessionId: uuid("session_id").notNull().references(() => authSessions.id, { onDelete: "cascade" }),
  createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  consumedAt: timestamp("consumed_at", { withTimezone: true }),
  deviceHash: varchar("device_hash", { length: 64 }),
}, (t) => ({
  sessionIdx: index("native_refresh_tokens_session_idx").on(t.sessionId),
}));

// Encrypted, short-lived recovery entries so dropped refresh responses survive Render restarts/sleeps.
export const nativeRefreshRecoveries = pgTable("native_refresh_recoveries", {
  recoveryKey: varchar("recovery_key", { length: 64 }).primaryKey(),
  sessionId: uuid("session_id").notNull().references(() => authSessions.id, { onDelete: "cascade" }),
  userId: integer("user_id").notNull().references(() => users.id, { onDelete: "cascade" }),
  nextTokenHash: varchar("next_token_hash", { length: 64 }).notNull(),
  sealedToken: text("sealed_token").notNull(),
  expiresAt: timestamp("expires_at", { withTimezone: true }).notNull(),
}, (t) => ({
  sessionIdx: index("native_refresh_recoveries_session_idx").on(t.sessionId),
  userIdx: index("native_refresh_recoveries_user_idx").on(t.userId),
  expiryIdx: index("native_refresh_recoveries_expiry_idx").on(t.expiresAt),
}));

// A native installation registration is scoped to one revocable session.
// No provider token or delivery status is stored at this foundation stage.
export const nativeInstallations = pgTable("native_installations", {
  id: uuid("id").primaryKey(),
  sessionId: uuid("session_id").notNull().unique().references(() => authSessions.id, { onDelete: "cascade" }),
  createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  revokedAt: timestamp("revoked_at", { withTimezone: true }),
});

// FCM routing credentials are encrypted; the fingerprint is only for uniqueness.
export const nativeFcmTokens = pgTable("native_fcm_tokens", {
  installationId: uuid("installation_id").primaryKey().references(() => nativeInstallations.id, { onDelete: "cascade" }),
  tokenHash: varchar("token_hash", { length: 64 }).notNull().unique(),
  encryptedToken: text("encrypted_token").notNull(),
  tenantId: integer("tenant_id"),
  updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
});

/** Convites de indicação criados por usuários finais. */
export const rateLimits = pgTable("rate_limits", {
  key: text("key").primaryKey(),
  count: integer("count").notNull().default(0),
  resetAt: timestamp("resetAt").notNull(),
  updatedAt: timestamp("updatedAt").notNull().defaultNow(),
}, (t) => ({ resetIdx: index("idx_rate_limits_resetAt").on(t.resetAt) }));

export const referralInvites = pgTable("referral_invites", {
  id: serial("id").primaryKey(),
  tenantId: integer("tenantId").notNull().references(() => tenants.id, { onDelete: "cascade" }),
  adminId: integer("adminId").notNull().references(() => users.id, { onDelete: "cascade" }),
  inviterUserId: integer("inviterUserId").notNull().references(() => users.id, { onDelete: "cascade" }),
  invitedUserId: integer("invitedUserId").references(() => users.id, { onDelete: "set null" }),
  tokenHash: varchar("tokenHash", { length: 64 }).notNull().unique(),
  recipientName: varchar("recipientName", { length: 255 }),
  recipientEmail: varchar("recipientEmail", { length: 320 }),
  recipientPhone: varchar("recipientPhone", { length: 64 }),
  status: varchar("status", { length: 24 }).notNull().default("pending"),
  openedAt: timestamp("openedAt"),
  acceptedAt: timestamp("acceptedAt"),
  expiresAt: timestamp("expiresAt").notNull(),
  revokedAt: timestamp("revokedAt"),
  createdAt: timestamp("createdAt").defaultNow().notNull(),
  updatedAt: timestamp("updatedAt").defaultNow().notNull(),
}, (t) => ({
  idxReferralTenantAdmin: index("idx_referral_tenant_admin").on(t.tenantId, t.adminId),
  idxReferralInviter: index("idx_referral_inviter").on(t.inviterUserId),
  idxReferralStatus: index("idx_referral_status").on(t.status, t.expiresAt),
}));

/** Confirmações manuais de assinatura para indicações.
 * Pagamentos do Mercado Pago continuam sendo lidos da tabela payments. */
export const referralSubscriptionConfirmations = pgTable("referral_subscription_confirmations", {
  id: serial("id").primaryKey(),
  referralInviteId: integer("referralInviteId").notNull().references(() => referralInvites.id, { onDelete: "cascade" }),
  tenantId: integer("tenantId").notNull().references(() => tenants.id, { onDelete: "cascade" }),
  adminId: integer("adminId").notNull().references(() => users.id, { onDelete: "cascade" }),
  invitedUserId: integer("invitedUserId").notNull().references(() => users.id, { onDelete: "cascade" }),
  source: varchar("source", { length: 24 }).notNull().default("manual"),
  paymentMethod: varchar("paymentMethod", { length: 24 }).notNull().default("pix"),
  amountCents: integer("amountCents"),
  currency: varchar("currency", { length: 8 }).notNull().default("BRL"),
  note: text("note"),
  confirmedAt: timestamp("confirmedAt").defaultNow().notNull(),
  confirmedByAdminId: integer("confirmedByAdminId").notNull().references(() => users.id, { onDelete: "restrict" }),
  canceledAt: timestamp("canceledAt"),
  canceledByAdminId: integer("canceledByAdminId").references(() => users.id, { onDelete: "set null" }),
  cancelReason: text("cancelReason"),
  rewardStatus: varchar("rewardStatus", { length: 24 }).notNull().default("pending"),
  rewardUpdatedAt: timestamp("rewardUpdatedAt"),
  rewardUpdatedByAdminId: integer("rewardUpdatedByAdminId").references(() => users.id, { onDelete: "set null" }),
  createdAt: timestamp("createdAt").defaultNow().notNull(),
  updatedAt: timestamp("updatedAt").defaultNow().notNull(),
}, (t) => ({
  uqReferralSubscriptionInvite: uniqueIndex("uq_referral_subscription_invite").on(t.referralInviteId),
  idxReferralSubscriptionScope: index("idx_referral_subscription_scope").on(t.tenantId, t.adminId),
  idxReferralSubscriptionUser: index("idx_referral_subscription_user").on(t.invitedUserId),
}));

/** Histórico imutável das ações manuais em indicações. */
export const referralSubscriptionEvents = pgTable("referral_subscription_events", {
  id: serial("id").primaryKey(),
  confirmationId: integer("confirmationId").references(() => referralSubscriptionConfirmations.id, { onDelete: "set null" }),
  referralInviteId: integer("referralInviteId").notNull().references(() => referralInvites.id, { onDelete: "cascade" }),
  tenantId: integer("tenantId").notNull().references(() => tenants.id, { onDelete: "cascade" }),
  adminId: integer("adminId").notNull().references(() => users.id, { onDelete: "cascade" }),
  actorAdminId: integer("actorAdminId").notNull().references(() => users.id, { onDelete: "restrict" }),
  eventType: varchar("eventType", { length: 40 }).notNull(),
  metadata: json("metadata").$type<Record<string, unknown>>().default({}),
  createdAt: timestamp("createdAt").defaultNow().notNull(),
}, (t) => ({
  idxReferralSubscriptionEventsInvite: index("idx_referral_subscription_events_invite").on(t.referralInviteId, t.createdAt),
  idxReferralSubscriptionEventsScope: index("idx_referral_subscription_events_scope").on(t.tenantId, t.adminId, t.createdAt),
}));


/** Segurança de administradores e dispositivos confiáveis */
export const adminSecurity = pgTable("admin_security", {
  userId: integer("userId").primaryKey().references(() => users.id, { onDelete: "cascade" }),
  authorizationKeyHash: text("authorizationKeyHash").notNull(),
  keyCreatedAt: timestamp("keyCreatedAt").defaultNow().notNull(),
  failedAttempts: integer("failedAttempts").notNull().default(0),
  lockedUntil: timestamp("lockedUntil"),
  updatedAt: timestamp("updatedAt").defaultNow().notNull(),
});

export const trustedDevices = pgTable("trusted_devices", {
  id: serial("id").primaryKey(),
  userId: integer("userId").notNull().references(() => users.id, { onDelete: "cascade" }),
  tokenHash: text("tokenHash").notNull().unique(),
  deviceName: varchar("deviceName", { length: 160 }),
  userAgent: text("userAgent"),
  ipAddress: varchar("ipAddress", { length: 64 }),
  createdAt: timestamp("createdAt").defaultNow().notNull(),
  lastSeenAt: timestamp("lastSeenAt").defaultNow().notNull(),
  revokedAt: timestamp("revokedAt"),
}, (t) => ({ idxTrustedDevicesUser: index("idx_trusted_devices_user").on(t.userId) }));

export const securityEvents = pgTable("security_events", {
  id: serial("id").primaryKey(),
  userId: integer("userId").references(() => users.id, { onDelete: "set null" }),
  eventType: varchar("eventType", { length: 80 }).notNull(),
  ipAddress: varchar("ipAddress", { length: 64 }),
  userAgent: text("userAgent"),
  metadata: json("metadata").$type<Record<string, unknown>>().default({}),
  createdAt: timestamp("createdAt").defaultNow().notNull(),
});

/** Financeiro, assinaturas e créditos extras */
export const subscriptions = pgTable("subscriptions", {
  id: serial("id").primaryKey(),
  tenantId: integer("tenantId").notNull().references(() => tenants.id, { onDelete: "cascade" }).unique(),
  plan: planEnum("plan").notNull(),
  status: varchar("status", { length: 32 }).notNull().default("pending"),
  provider: varchar("provider", { length: 32 }).notNull().default("mercado_pago"),
  providerSubscriptionId: varchar("providerSubscriptionId", { length: 160 }),
  currentPeriodStart: timestamp("currentPeriodStart"),
  currentPeriodEnd: timestamp("currentPeriodEnd"),
  nextBillingAt: timestamp("nextBillingAt"),
  canceledAt: timestamp("canceledAt"),
  createdAt: timestamp("createdAt").defaultNow().notNull(),
  updatedAt: timestamp("updatedAt").defaultNow().notNull(),
});

export const payments = pgTable("payments", {
  id: serial("id").primaryKey(),
  tenantId: integer("tenantId").notNull().references(() => tenants.id, { onDelete: "cascade" }),
  userId: integer("userId").references(() => users.id, { onDelete: "set null" }),
  kind: varchar("kind", { length: 32 }).notNull(),
  plan: planEnum("plan"),
  creditPackId: varchar("creditPackId", { length: 64 }),
  amountCents: integer("amountCents").notNull(),
  currency: varchar("currency", { length: 8 }).notNull().default("BRL"),
  status: varchar("status", { length: 32 }).notNull().default("pending"),
  provider: varchar("provider", { length: 32 }).notNull().default("mercado_pago"),
  providerPaymentId: varchar("providerPaymentId", { length: 160 }).unique(),
  externalReference: varchar("externalReference", { length: 160 }).notNull().unique(),
  checkoutUrl: text("checkoutUrl"),
  paidAt: timestamp("paidAt"),
  rawPayload: json("rawPayload").$type<Record<string, unknown>>().default({}),
  createdAt: timestamp("createdAt").defaultNow().notNull(),
  updatedAt: timestamp("updatedAt").defaultNow().notNull(),
}, (t) => ({ idxPaymentsTenant: index("idx_payments_tenant").on(t.tenantId, t.createdAt) }));

export const creditWallets = pgTable("credit_wallets", {
  tenantId: integer("tenantId").primaryKey().references(() => tenants.id, { onDelete: "cascade" }),
  balance: integer("balance").notNull().default(0),
  updatedAt: timestamp("updatedAt").defaultNow().notNull(),
});

export const creditTransactions = pgTable("credit_transactions", {
  id: serial("id").primaryKey(),
  tenantId: integer("tenantId").notNull().references(() => tenants.id, { onDelete: "cascade" }),
  type: varchar("type", { length: 32 }).notNull(),
  amount: integer("amount").notNull(),
  balanceAfter: integer("balanceAfter").notNull(),
  paymentId: integer("paymentId").references(() => payments.id, { onDelete: "set null" }),
  description: text("description"),
  createdAt: timestamp("createdAt").defaultNow().notNull(),
}, (t) => ({ idxCreditTransactionsTenant: index("idx_credit_transactions_tenant").on(t.tenantId, t.createdAt) }));

export const paymentWebhookEvents = pgTable("payment_webhook_events", {
  id: serial("id").primaryKey(),
  provider: varchar("provider", { length: 32 }).notNull(),
  eventId: varchar("eventId", { length: 180 }).notNull().unique(),
  eventType: varchar("eventType", { length: 80 }),
  payload: json("payload").$type<Record<string, unknown>>().default({}),
  processedAt: timestamp("processedAt").defaultNow().notNull(),
});

/**
 * Grupos (isolados por Tenant e por Admin criador)
 */
export const groups = pgTable(
  "groups",
  {
    id: serial("id").primaryKey(),
    tenantId: integer("tenantId").notNull(),
    createdByAdminId: integer("createdByAdminId").notNull(),

    name: varchar("name", { length: 255 }).notNull(),
    description: text("description"),
    createdAt: timestamp("createdAt").defaultNow().notNull(),
    updatedAt: timestamp("updatedAt").defaultNow().notNull(),
  },
  (t) => ({
    idxGroupsTenantCreatedBy: index("idx_groups_tenant_createdby").on(
      t.tenantId,
      t.createdByAdminId
    ),
  })
);

export type Group = typeof groups.$inferSelect;
export type InsertGroup = typeof groups.$inferInsert;

/**
 * Relação user <-> group
 */
export const userGroups = pgTable(
  "user_groups",
  {
    id: serial("id").primaryKey(),
    userId: integer("userId").notNull(),
    groupId: integer("groupId").notNull(),
    createdAt: timestamp("createdAt").defaultNow().notNull(),
  },
  (t) => ({
    uqUserGroup: uniqueIndex("uq_user_groups_user_group").on(t.userId, t.groupId),
    idxUserGroupsGroup: index("idx_user_groups_group").on(t.groupId),
    idxUserGroupsUser: index("idx_user_groups_user").on(t.userId),
  })
);

/**
 * Notificações/Mensagens (isoladas por tenant e criadas por admin/owner)
 */
export const notifications = pgTable(
  "notifications",
  {
    id: serial("id").primaryKey(),
    tenantId: integer("tenantId").notNull(),
    title: varchar("title", { length: 255 }).notNull(),
    content: text("content").notNull(),

    priority: priorityEnum("priority").notNull().default("normal"),

    createdBy: integer("createdBy").notNull(),
    createdAt: timestamp("createdAt").defaultNow().notNull(),

    targetType: targetTypeEnum("targetType").notNull().default("all"),
    targetIds: json("targetIds").$type<number[]>().default([]),

    imageUrl: varchar("imageUrl", { length: 500 }),
    feedbackSegment: varchar("feedbackSegment", { length: 80 }).notNull().default("generic"),
    feedbackOptions: json("feedbackOptions").$type<Array<{ key: string; label: string; emoji: string }>>().default([]),

    isScheduled: boolean("isScheduled").notNull().default(false),
    scheduledFor: timestamp("scheduledFor"),

    recurrence: recurrenceEnum("recurrence").notNull().default("none"),

    scheduleId: integer("scheduleId"),

    isActive: boolean("isActive").notNull().default(true),
  },
  (t) => ({
    idxNotificationsTenantCreatedAt: index("idx_notifications_tenant_createdat").on(
      t.tenantId,
      t.createdAt
    ),
    idxNotificationsTenantCreatedBy: index("idx_notifications_tenant_createdby").on(
      t.tenantId,
      t.createdBy,
      t.createdAt
    ),
  })
);

export type Notification = typeof notifications.$inferSelect;
export type InsertNotification = typeof notifications.$inferInsert;

/**
 * Agendamentos (recorrência real usa nextRunAt)
 */
export const schedules = pgTable(
  "schedules",
  {
    id: serial("id").primaryKey(),
    tenantId: integer("tenantId").notNull(),
    title: varchar("title", { length: 255 }).notNull(),
    content: text("content").notNull(),

    priority: priorityEnum("priority").notNull().default("normal"),

    createdBy: integer("createdBy").notNull(),
    createdAt: timestamp("createdAt").defaultNow().notNull(),

    targetType: targetTypeEnum("targetType").notNull().default("all"),
    targetIds: json("targetIds").$type<number[]>().default([]),
    imageUrl: varchar("imageUrl", { length: 500 }),
    feedbackSegment: varchar("feedbackSegment", { length: 80 }).notNull().default("generic"),
    feedbackOptions: json("feedbackOptions").$type<Array<{ key: string; label: string; emoji: string }>>().default([]),

    scheduledFor: timestamp("scheduledFor").notNull(),
    recurrence: recurrenceEnum("recurrence").notNull().default("none"),

    isActive: boolean("isActive").notNull().default(true),
    lastExecutedAt: timestamp("lastExecutedAt"),
    lastRunAt: timestamp("lastRunAt"),
    lastRunStatus: varchar("lastRunStatus", { length: 24 }),
    lastRunMessage: text("lastRunMessage"),
    lastNotificationId: integer("lastNotificationId"),
    lastTargetCount: integer("lastTargetCount").default(0),
    lastSuccessCount: integer("lastSuccessCount").default(0),
    lastFailureCount: integer("lastFailureCount").default(0),

    nextRunAt: timestamp("nextRunAt"),
  },
  (t) => ({
    idxSchedulesDue: index("idx_schedules_due").on(t.isActive, t.nextRunAt),
    idxSchedulesTenant: index("idx_schedules_tenant").on(t.tenantId),
    idxSchedulesTenantCreatedBy: index("idx_schedules_tenant_createdby").on(t.tenantId, t.createdBy, t.id),
  })
);

export type Schedule = typeof schedules.$inferSelect;
export type InsertSchedule = typeof schedules.$inferInsert;

/**
 * Entregas (inbox do usuário)
 */
export const deliveries = pgTable(
  "deliveries",
  {
    id: serial("id").primaryKey(),
    tenantId: integer("tenantId").notNull(),
    notificationId: integer("notificationId").notNull(),
    userId: integer("userId").notNull(),

    status: deliveryStatusEnum("status").notNull().default("sent"),

    deliveredAt: timestamp("deliveredAt"),
    readAt: timestamp("readAt"),

    isRead: boolean("isRead").notNull().default(false),

    errorMessage: text("errorMessage"),

    feedback: text("feedback"),
    feedbackAt: timestamp("feedbackAt"),
  },
  (t) => ({
    idxDeliveriesUser: index("idx_deliveries_user").on(t.userId, t.isRead, t.id),
    idxDeliveriesTenant: index("idx_deliveries_tenant").on(t.tenantId),
    uniqDelivery: uniqueIndex("uniq_deliveries_tenant_notification_user").on(t.tenantId, t.notificationId, t.userId),
  })
);

export type Delivery = typeof deliveries.$inferSelect;
export type InsertDelivery = typeof deliveries.$inferInsert;

/**
 * Push Subscriptions (Web Push)
 * Um usuário pode ter múltiplos devices/browsers.
 */
export const pushSubscriptions = pgTable(
  "push_subscriptions",
  {
    id: serial("id").primaryKey(),
    userId: integer("userId")
      .notNull()
      .references(() => users.id, { onDelete: "cascade" }),
    tenantId: integer("tenantId"),
    endpoint: text("endpoint").notNull().unique(),
    p256dh: text("p256dh").notNull(),
    auth: text("auth").notNull(),
    userAgent: text("userAgent"),
    createdAt: timestamp("createdAt").defaultNow().notNull(),
    updatedAt: timestamp("updatedAt").defaultNow().notNull(),
  },
  (t) => ({
    idxPushSubsUser: index("idx_push_subscriptions_user").on(t.userId),
    idxPushSubsTenantUser: index("idx_push_subscriptions_tenant_user").on(t.tenantId, t.userId),
  })
);

/* =========================
   Job queue (DB-based)
   - Used to process scheduled dispatch at scale
   - Also enables idempotency via dedupeKey
========================= */
export const jobStatusEnum = pgEnum("job_status", [
  "queued",
  "processing",
  "done",
  "failed",
]);

export const jobQueue = pgTable(
  "job_queue",
  {
    id: serial("id").primaryKey(),
    type: varchar("type", { length: 80 }).notNull(),
    status: jobStatusEnum("status").notNull().default("queued"),
    dedupeKey: varchar("dedupe_key", { length: 200 }),

    // JSON payload (stored as text for portability)
    payload: text("payload").notNull(),

    runAt: timestamp("run_at", { withTimezone: true })
      .notNull()
      .defaultNow(),
    lockedAt: timestamp("locked_at", { withTimezone: true }),
    attempts: integer("attempts").notNull().default(0),
    lastError: text("last_error"),

    createdAt: timestamp("created_at", { withTimezone: true })
      .notNull()
      .defaultNow(),
    updatedAt: timestamp("updated_at", { withTimezone: true })
      .notNull()
      .defaultNow(),
  },
  (t) => ({
    dedupeKeyUq: uniqueIndex("job_queue_dedupe_key_uq").on(t.dedupeKey),
    statusRunAtIdx: index("job_queue_status_run_at_idx").on(t.status, t.runAt),
  })
);

export const files = pgTable(
  "files",
  {
    id: serial("id").primaryKey(),
    tenantId: integer("tenantId").notNull(),
    filename: varchar("filename", { length: 255 }).notNull(),
    fileKey: varchar("fileKey", { length: 500 }).notNull(),
    url: varchar("url", { length: 500 }).notNull(),
    mimeType: varchar("mimeType", { length: 100 }),
    fileSize: integer("fileSize"),
    uploadedBy: integer("uploadedBy").notNull(),
    uploadedAt: timestamp("uploadedAt").defaultNow().notNull(),
    relatedNotificationId: integer("relatedNotificationId"),
    isPublic: boolean("isPublic").notNull().default(false),
  },
  (t) => ({
    idxFilesTenant: index("idx_files_tenant").on(t.tenantId),
    idxFilesTenantUploadedBy: index("idx_files_tenant_uploadedby").on(t.tenantId, t.uploadedBy, t.id),
  })
);

export type File = typeof files.$inferSelect;
export type InsertFile = typeof files.$inferInsert;

// Additive tracking for new direct uploads. Absence of a row means legacy.
export const fileUploadLifecycle = pgTable("file_upload_lifecycle", {
  fileId: integer("file_id").primaryKey().references(() => files.id, { onDelete: "cascade" }),
  state: varchar("state", { length: 24 }).notNull().default("PENDING"),
  createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  expiresAt: timestamp("expires_at", { withTimezone: true }).notNull(),
  confirmedAt: timestamp("confirmed_at", { withTimezone: true }),
  updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
}, (t) => ({
  stateExpiryIdx: index("idx_file_upload_lifecycle_state_expiry").on(t.state, t.expiresAt),
}));

/**
 * Coleção pessoal de figurinhas (sincronizada entre PWA e Android, isolada por usuário e tenant)
 */
export const personalStickers = pgTable(
  "personal_stickers",
  {
    id: serial("id").primaryKey(),
    tenantId: integer("tenantId").notNull().references(() => tenants.id, { onDelete: "cascade" }),
    userId: integer("userId").notNull().references(() => users.id, { onDelete: "cascade" }),
    fileId: integer("fileId").notNull().references(() => files.id, { onDelete: "cascade" }),
    name: varchar("name", { length: 120 }).notNull(),
    category: varchar("category", { length: 60 }).notNull().default("geral"),
    fileKey: varchar("fileKey", { length: 500 }).notNull(),
    mimeType: varchar("mimeType", { length: 64 }).notNull().default("image/png"),
    width: integer("width").notNull().default(512),
    height: integer("height").notNull().default(512),
    fileSize: integer("fileSize").notNull().default(0),
    hasTransparency: boolean("hasTransparency").notNull().default(true),
    sourcePlatform: varchar("sourcePlatform", { length: 24 }).notNull().default("pwa"),
    createdAt: timestamp("createdAt").defaultNow().notNull(),
    updatedAt: timestamp("updatedAt").defaultNow().notNull(),
  },
  (t) => ({
    idxPersonalStickersOwner: index("idx_personal_stickers_owner").on(t.tenantId, t.userId, t.createdAt),
    idxPersonalStickersFile: index("idx_personal_stickers_file").on(t.fileId),
  })
);

export type PersonalSticker = typeof personalStickers.$inferSelect;
export type InsertPersonalSticker = typeof personalStickers.$inferInsert;

/**
 * Logs (isolados por tenant e opcionalmente por admin)
 */
export const logs = pgTable(
  "logs",
  {
    id: serial("id").primaryKey(),
    tenantId: integer("tenantId"),
    createdByAdminId: integer("createdByAdminId"),
    userId: integer("userId"),
    action: varchar("action", { length: 255 }).notNull(),
    entityType: varchar("entityType", { length: 100 }),
    entityId: integer("entityId"),
    details: text("details"),
    createdAt: timestamp("createdAt").defaultNow().notNull(),
  },
  (t) => ({
    idxLogsTenant: index("idx_logs_tenant").on(t.tenantId, t.createdAt),
    idxLogsTenantCreatedBy: index("idx_logs_tenant_createdby").on(t.tenantId, t.createdByAdminId, t.createdAt),
  })
);

/**
 * Capturas de diagnóstico sob demanda.
 * O admin do tenant inicia/encerra; os eventos expiram sete dias após o encerramento.
 */
export const diagnosticCaptures = pgTable(
  "diagnostic_captures",
  {
    id: serial("id").primaryKey(),
    tenantId: integer("tenantId")
      .notNull()
      .references(() => tenants.id, { onDelete: "cascade" }),
    userId: integer("userId")
      .notNull()
      .references(() => users.id, { onDelete: "cascade" }),
    requestedByUserId: integer("requestedByUserId")
      .notNull()
      .references(() => users.id, { onDelete: "cascade" }),
    status: varchar("status", { length: 20 }).notNull().default("recording"),
    startedAt: timestamp("startedAt").defaultNow().notNull(),
    stoppedAt: timestamp("stoppedAt"),
    expiresAt: timestamp("expiresAt").notNull(),
    createdAt: timestamp("createdAt").defaultNow().notNull(),
  },
  (t) => ({
    idxDiagnosticCapturesTenantUser: index("idx_diagnostic_captures_tenant_user").on(t.tenantId, t.userId),
    idxDiagnosticCapturesExpires: index("idx_diagnostic_captures_expires").on(t.expiresAt),
  }),
);

export const diagnosticCaptureEvents = pgTable(
  "diagnostic_capture_events",
  {
    id: serial("id").primaryKey(),
    captureId: integer("captureId")
      .notNull()
      .references(() => diagnosticCaptures.id, { onDelete: "cascade" }),
    tenantId: integer("tenantId")
      .notNull()
      .references(() => tenants.id, { onDelete: "cascade" }),
    userId: integer("userId")
      .notNull()
      .references(() => users.id, { onDelete: "cascade" }),
    installationId: varchar("installationId", { length: 100 }).notNull(),
    clientEventId: varchar("clientEventId", { length: 100 }).notNull(),
    eventAt: timestamp("eventAt").notNull(),
    receivedAt: timestamp("receivedAt").defaultNow().notNull(),
    level: varchar("level", { length: 20 }).notNull(),
    source: varchar("source", { length: 100 }).notNull(),
    message: text("message").notNull(),
    details: json("details"),
    path: text("path"),
  },
  (t) => ({
    idxDiagnosticEventsCapture: index("idx_diagnostic_events_capture").on(t.captureId, t.eventAt),
    uniqDiagnosticClientEvent: uniqueIndex("uniq_diagnostic_client_event").on(t.captureId, t.installationId, t.clientEventId),
  }),
);

/** Central de Marketing: segmentos por administrador e modelos reutilizáveis. */
export const adminMarketingSegments = pgTable(
  "admin_marketing_segments",
  {
    id: serial("id").primaryKey(),
    userId: integer("userId").notNull().references(() => users.id, { onDelete: "cascade" }),
    segment: varchar("segment", { length: 80 }).notNull(),
    createdAt: timestamp("createdAt").defaultNow().notNull(),
  },
  (t) => ({ uniqAdminSegment: uniqueIndex("uniq_admin_marketing_segment").on(t.userId, t.segment) })
);

export const marketingTemplates = pgTable(
  "marketing_templates",
  {
    id: serial("id").primaryKey(),
    tenantId: integer("tenantId").references(() => tenants.id, { onDelete: "cascade" }),
    createdByUserId: integer("createdByUserId").notNull().references(() => users.id, { onDelete: "cascade" }),
    scope: varchar("scope", { length: 20 }).notNull(), // global | company | personal
    segment: varchar("segment", { length: 80 }).notNull().default("generic"),
    category: varchar("category", { length: 80 }),
    title: varchar("title", { length: 180 }).notNull(),
    body: text("body").notNull(),
    active: boolean("active").notNull().default(true),
    createdAt: timestamp("createdAt").defaultNow().notNull(),
    updatedAt: timestamp("updatedAt").defaultNow().notNull(),
  },
  (t) => ({
    idxMarketingTemplatesTenant: index("idx_marketing_templates_tenant").on(t.tenantId, t.scope),
    idxMarketingTemplatesSegment: index("idx_marketing_templates_segment").on(t.segment, t.active),
  })
);

/** Reações configuráveis por segmento, com fallback global por tenant. */
export const feedbackPresets = pgTable(
  "feedback_presets",
  {
    id: serial("id").primaryKey(),
    tenantId: integer("tenantId").references(() => tenants.id, { onDelete: "cascade" }),
    segment: varchar("segment", { length: 80 }).notNull().default("generic"),
    key: varchar("key", { length: 80 }).notNull(),
    label: varchar("label", { length: 120 }).notNull(),
    emoji: varchar("emoji", { length: 16 }).notNull().default("💬"),
    order: integer("order").notNull().default(0),
    active: boolean("active").notNull().default(true),
    createdByUserId: integer("createdByUserId").references(() => users.id, { onDelete: "set null" }),
    createdAt: timestamp("createdAt").defaultNow().notNull(),
    updatedAt: timestamp("updatedAt").defaultNow().notNull(),
  },
  (t) => ({
    idxFeedbackPresetSegment: index("idx_feedback_preset_segment").on(t.segment, t.active, t.order),
  })
);

export type FeedbackPreset = typeof feedbackPresets.$inferSelect;

