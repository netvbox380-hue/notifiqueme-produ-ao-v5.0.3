package work.notifique_me.nativeapp.api

import work.notifique_me.nativeapp.auth.NativeSession
import work.notifique_me.nativeapp.auth.NativeSessionManager

/**
 * Liga o cliente tRPC ao NativeSessionManager existente. Não existe segunda implementação de
 * sessão: toda leitura, rotação e persistência continua acontecendo dentro do manager, que já
 * serializa a rotação de uso único e grava o registro de revogação antes de qualquer I/O.
 *
 * [rejectedAccessToken] é repassado como o token que falhou, para que o manager rotacione em vez
 * de devolver a sessão corrente quando ela ainda parece válida pelo relógio local.
 *
 * Sem laço de renovação: uma chamada do cliente pede no máximo uma rotação, porque o token
 * rejeitado só é repassado uma vez (ver TrpcClient.call). Chamadas concorrentes que recebem 401
 * com o mesmo token convergem para uma única rotação, pois o manager compara o token apresentado
 * com o token corrente antes de qualquer I/O de rede.
 */
internal class ManagedTrpcSessions(private val manager: NativeSessionManager) : TrpcSessionProvider {
    override fun current(rejectedAccessToken: String?): NativeSession =
        manager.refreshIfNeeded(rejectedAccessToken)
}
