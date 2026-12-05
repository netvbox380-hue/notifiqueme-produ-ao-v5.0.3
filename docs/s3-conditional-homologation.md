# Homologação S3 condicional (ambiente isolado)

Não executar contra o bucket de produção. Provisionar um bucket AWS S3 dedicado cujo nome termine em `-test`, com credenciais temporárias ou dedicadas e permissões GetObject, PutObject e DeleteObject **somente** no prefixo `notifiqueme-ci-probes/*`. Configurar expiração de objetos e versões de teste no bucket (defesa adicional contra interrupções do processo). Não usar credenciais MY_AWS_*.

Variáveis de ambiente (não salvar segredos no Git):
- NOTIFIQUEME_S3_TEST_ENABLE=true
- NOTIFIQUEME_S3_TEST_BUCKET
- NOTIFIQUEME_S3_TEST_REGION
- NOTIFIQUEME_S3_TEST_ORIGIN (origem exata da PWA, incluindo esquema)
- NOTIFIQUEME_S3_TEST_ACCESS_KEY_ID
- NOTIFIQUEME_S3_TEST_SECRET_ACCESS_KEY
- NOTIFIQUEME_S3_TEST_SESSION_TOKEN (se temporárias)

CORS de exemplo **para o bucket de teste** (preservar as regras existentes em produção):
```json
[{"AllowedOrigins":["https://SEU-DOMINIO"],"AllowedMethods":["PUT","GET","HEAD"],"AllowedHeaders":["content-type","if-none-match"],"MaxAgeSeconds":300}]
```

Com Node 22 e dependências instaladas, executar:
```sh
node scripts/verify-s3-conditional.mjs
```

O script usa duas chaves aleatórias exclusivamente no prefixo de teste, valida preflight, primeira gravação, sobrescrita, ausência da condição assinada, concorrência e conteúdo preservado, e tenta excluir as duas chaves no final. Não altera CORS nem configurações do bucket, não utiliza PostgreSQL e não imprime URLs assinadas. Em caso de falha de limpeza, verificar somente as chaves de teste registradas.

O teste HTTP não substitui a execução em navegador real (especialmente Safari/iOS). Antes de ativar VITE_S3_CREATE_ONLY_UPLOADS=true no build da PWA, validar CORS e uploads nos navegadores suportados e revisar políticas do bucket. Clientes antigos ainda utilizam o contrato legado; esta flag não impõe proteção universal no servidor.
