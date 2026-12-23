import { z } from "zod";
import { desc, eq } from "drizzle-orm";
import { TRPCError } from "@trpc/server";
import { router, protectedProcedure } from "../_core/trpc";
import { getDb } from "../db";
import { creditTransactions, creditWallets, payments, subscriptions } from "../../drizzle/schema";
import { createPreference, createRecurringSubscription, mercadoPagoConfigured } from "../_core/mercadoPago";
import { EXTRA_CREDIT_PACKS, PLANS } from "../_core/plans";
import { optionalEmailSchema } from "../_core/mediaUrl";
function tenantUser(ctx:any){
  if(!ctx.user || ctx.user.role !== "admin") {
    throw new TRPCError({code:"FORBIDDEN",message:"Somente administradores da empresa podem gerenciar cobrança"});
  }
  if(!ctx.user.tenantId) throw new TRPCError({code:"FORBIDDEN",message:"Conta sem tenant"});
  return {tenantId:Number(ctx.user.tenantId),userId:Number(ctx.user.id)};
}
export const billingRouter=router({
  status: protectedProcedure.query(async({ctx})=>{ const {tenantId}=tenantUser(ctx); const db=await getDb(); return {configured:mercadoPagoConfigured(),subscription:(await db.select().from(subscriptions).where(eq(subscriptions.tenantId,tenantId)).limit(1))[0]||null,wallet:(await db.select().from(creditWallets).where(eq(creditWallets.tenantId,tenantId)).limit(1))[0]||{tenantId,balance:0}}; }),
  history: protectedProcedure.query(async({ctx})=>{
    const {tenantId}=tenantUser(ctx);
    const db=await getDb();
    return db.select({
      id: payments.id,
      tenantId: payments.tenantId,
      userId: payments.userId,
      kind: payments.kind,
      plan: payments.plan,
      creditPackId: payments.creditPackId,
      amountCents: payments.amountCents,
      currency: payments.currency,
      status: payments.status,
      provider: payments.provider,
      providerPaymentId: payments.providerPaymentId,
      externalReference: payments.externalReference,
      checkoutUrl: payments.checkoutUrl,
      paidAt: payments.paidAt,
      createdAt: payments.createdAt,
      updatedAt: payments.updatedAt,
    }).from(payments).where(eq(payments.tenantId,tenantId)).orderBy(desc(payments.createdAt)).limit(100);
  }),
  creditHistory: protectedProcedure.query(async({ctx})=>{ const {tenantId}=tenantUser(ctx); const db=await getDb(); return db.select().from(creditTransactions).where(eq(creditTransactions.tenantId,tenantId)).orderBy(desc(creditTransactions.createdAt)).limit(100); }),
  createPlanCheckout: protectedProcedure.input(z.object({plan:z.enum(["basic","pro","enterprise"]),recurring:z.boolean().default(true),payerEmail:optionalEmailSchema})).mutation(async({ctx,input})=>{ if(!mercadoPagoConfigured()) throw new TRPCError({code:"PRECONDITION_FAILED",message:"Gateway de pagamento não configurado"}); const ids=tenantUser(ctx); if(input.recurring){ const email=input.payerEmail||ctx.user.email; if(!email) throw new TRPCError({code:"BAD_REQUEST",message:"Informe um e-mail para cobrança recorrente"}); return createRecurringSubscription({...ids,plan:input.plan,payerEmail:email}); } return createPreference({...ids,kind:"plan",plan:input.plan}); }),
  createCreditCheckout: protectedProcedure.input(z.object({packId:z.enum(["extra-1000","extra-3000","extra-5000"])})).mutation(async({ctx,input})=>{ if(!mercadoPagoConfigured()) throw new TRPCError({code:"PRECONDITION_FAILED",message:"Gateway de pagamento não configurado"}); return createPreference({...tenantUser(ctx),kind:"credits",creditPackId:input.packId}); }),
  catalog: protectedProcedure.query(()=>({plans:Object.values(PLANS),extraCredits:EXTRA_CREDIT_PACKS})),
});
