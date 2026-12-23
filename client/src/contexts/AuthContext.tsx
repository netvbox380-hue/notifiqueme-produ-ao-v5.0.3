// client/src/contexts/AuthContext.tsx
import React, { createContext, useCallback, useContext, useMemo } from "react";
import { trpc } from "@/lib/trpc";
import { findExistingPushSubscription } from "@/lib/push";
import { useQueryClient } from "@tanstack/react-query";
import { clearDiagnosticLogs } from "@/lib/diagnostics";

export type UserRole = "user" | "admin" | "reseller" | "owner";

export interface UserData {
  id: number;
  openId: string;
  name: string | null;
  email: string | null;
  role: UserRole;
  tenantId: number | null;
}

interface AuthContextType {
  userData: UserData | null;
  loading: boolean;
  isAuthenticated: boolean;
  status: "loading" | "authenticated" | "unauthenticated" | "restricted" | "unavailable";
  error: unknown;

  // flags
  isAdmin: boolean; // owner OU admin com tenant
  isOwner: boolean;
  isReseller: boolean;
  isUser: boolean;
  isTenantAdmin: boolean; // admin com tenant

  login: (params: { loginId: string; password: string; name?: string; email?: string }) => Promise<any>;
  authorizeDevice: (params: { challengeToken: string; authorizationKey: string; deviceName?: string }) => Promise<void>;
  logout: () => Promise<void>;
  refresh: () => Promise<void>;
}

const AuthContext = createContext<AuthContextType | undefined>(undefined);

function normalizeMe(data: unknown): UserData | null {
  if (!data || typeof data !== "object") return null;

  const anyData = data as any;

  // formato { user: ... }
  if ("user" in anyData) {
    const u = anyData.user;
    if (!u || typeof u !== "object") return null;
    if (!("role" in u) || !("openId" in u)) return null;
    return u as UserData;
  }

  // formato user direto
  if ("role" in anyData && "openId" in anyData) {
    return anyData as UserData;
  }

  return null;
}

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const utils = trpc.useUtils();
  const queryClient = useQueryClient();

  const clearClientSessionState = useCallback(async () => {
    try {
      await queryClient.cancelQueries();
    } catch {}
    queryClient.clear();
    try { clearDiagnosticLogs(); } catch {}
    try { sessionStorage.removeItem("nm_admin_inbox_redirected"); } catch {}
    try { sessionStorage.removeItem("nm_message_prefill"); } catch {}
  }, [queryClient]);

  const meQuery = trpc.auth.me.useQuery(undefined, {
    retry: false,
    refetchOnWindowFocus: true,
    refetchOnReconnect: true,
    onError: (err: any) => {
      // ✅ evita estado “fantasma” e descarta cache da conta anterior quando sessão expira
      // (instanceof pode falhar no bundle, então checamos o formato)
      if (err?.data?.code === "UNAUTHORIZED") {
        utils.auth.me.setData(undefined, undefined);
        void clearClientSessionState();
      }
    },
  });

  const loginMutation = trpc.auth.login.useMutation({
    onSuccess: async () => {
      await utils.auth.me.invalidate();
    },
  });

  const authorizeDeviceMutation = trpc.auth.authorizeDevice.useMutation({ onSuccess: async () => { await utils.auth.me.invalidate(); } });
  const logoutMutation = trpc.auth.logout.useMutation();
  const unsubscribePushMutation = trpc.push.unsubscribe.useMutation();

  const login = useCallback(
    async ({
      loginId,
      password,
      name,
      email,
    }: {
      loginId: string;
      password: string;
      name?: string;
      email?: string;
    }) => {
      const openId = loginId.trim().toLowerCase();

      const result = await loginMutation.mutateAsync({
        loginId: openId,
        password,
        name: name?.trim() || undefined,
        email: email?.trim().toLowerCase() || undefined,
      });

      if (!(result as any)?.requiresDeviceAuthorization) {
        await clearClientSessionState();
        await utils.auth.me.refetch();
      }
      return result;
    },
    [loginMutation, utils.auth.me, clearClientSessionState]
  );


  const authorizeDevice = useCallback(async (params: { challengeToken: string; authorizationKey: string; deviceName?: string }) => {
    await authorizeDeviceMutation.mutateAsync(params);
    await clearClientSessionState();
    await utils.auth.me.refetch();
  }, [authorizeDeviceMutation, utils.auth.me, clearClientSessionState]);

  const logout = useCallback(async () => {
    // Desvincula este aparelho da conta atual sem cancelar a subscription
    // local. A próxima conta poderá reutilizar e reassociar o mesmo endpoint.
    try {
      const subscription = await findExistingPushSubscription();
      if (subscription) {
        await unsubscribePushMutation.mutateAsync({ endpoint: subscription.endpoint });
      }
    } catch {
      // Logout não pode ficar bloqueado por falha de rede/push.
    }

    // A saída local só é confirmada após revogação no servidor.
    // 401 significa que a sessão já não é válida; 503/rede deve preservar o estado.
    try {
      await logoutMutation.mutateAsync();
    } catch (error: any) {
      if (error?.data?.code !== "UNAUTHORIZED") throw error;
    }
    {
      window.dispatchEvent(new Event("notifique-me:auth-session-ended"));

      // Fronteira forte de sessão: nenhuma query/sessão da conta/tenant anterior
      // pode sobreviver ao logout e aparecer para a próxima identidade.
      await clearClientSessionState();

      // Hard replace desmonta toda a árvore autenticada e cria um cache novo.
      if (typeof window !== "undefined") {
        window.location.replace("/login");
      }
    }
  }, [logoutMutation, unsubscribePushMutation, clearClientSessionState]);

  const refresh = useCallback(async () => {
    await utils.auth.me.refetch();
  }, [utils.auth.me]);

  const authCode = (meQuery.error as any)?.data?.code;
  const status: AuthContextType["status"] = meQuery.isLoading
    ? "loading"
    : meQuery.isError
      ? authCode === "UNAUTHORIZED" ? "unauthenticated" : authCode === "FORBIDDEN" ? "restricted" : "unavailable"
      : normalizeMe(meQuery.data) ? "authenticated" : "unauthenticated";
  const userData = status === "authenticated" ? normalizeMe(meQuery.data) : null;

  const value = useMemo<AuthContextType>(() => {
    const role = userData?.role;
    const tenantId = userData?.tenantId ?? null;

    const isOwner = role === "owner";
    const isReseller = role === "reseller";
    const isTenantAdmin = role === "admin" && !!tenantId;
    const isUser = !!userData && role === "user";

    return {
      userData,
      status,
      error: meQuery.error,
      loading:
        meQuery.isLoading ||
        loginMutation.isPending ||
        authorizeDeviceMutation.isPending ||
        logoutMutation.isPending,
      isAuthenticated: Boolean(userData),

      isAdmin: isOwner || isReseller || isTenantAdmin,
      isOwner,
      isReseller,
      isTenantAdmin,
      isUser,

      login,
      authorizeDevice,
      logout,
      refresh,
    };
  }, [
    userData,
    status,
    meQuery.error,
    meQuery.isLoading,
    meQuery.isFetching,
    loginMutation.isPending,
    authorizeDeviceMutation.isPending,
    logoutMutation.isPending,
    login,
    authorizeDevice,
    logout,
    refresh,
  ]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth must be used within AuthProvider");
  return ctx;
}
