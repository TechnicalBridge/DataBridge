# Laboratorio del Incremento I

El overlay local usa la base `docker-compose.yml` y `deploy/lab-g2/compose.yml`, perfil `app`. No se combina con el overlay de producción. El candidato de Aplicación debe aportar el contrato activado con `CANONICAL_PROXY_ENABLED` en Gateway, Auth y Debt. Los perfiles de carga y los proveedores reales quedan fuera de esta topología.

| Tramo | Peer del receptor | Política |
|---|---|---|
| Cliente → Caddy | socket TLS | Único ingreso en loopback, TCP/UDP 18443 hacia 8443. Host localhost. CA interna propia, sin ACME público. |
| Caddy → portal | 172.29.240.2 | El listener en 172.29.240.3:8080 admite ese peer. El healthcheck usa otro listener en loopback. |
| Portal → Gateway | 172.29.240.10 | X-Forwarded-For con un literal y esquema HTTPS. Se eliminan Forwarded y X-Real-IP. |
| Gateway → Auth | 172.29.240.18 | Auth sólo acepta origen del peer de este tramo. |
| Gateway → Debt | 172.29.240.26 | Debt usa la misma procedencia para ContactoOrigen. |

Cada base comparte una red interna sólo con su aplicación. RabbitMQ usa redes distintas para Debt y Payments. Las llamadas entre servicios, JWKS y Mailpit disponen de redes dedicadas por pareja. La conectividad de una red Docker es bidireccional y la pertenencia no acredita identidad de aplicación. Se conservan las claves internas, JWT, roles y autorización por recurso.

## Validación y liberación

Usar un nombre de proyecto nuevo y un archivo de entorno efímero explícito, generado fuera del repositorio. Exigir llaves JWT sintéticas en un directorio nuevo referenciado por G2_JWT_DIRECTORY. Usar caché de imágenes y tags de aplicación exclusivos del proyecto. Verificar que el nombre no tiene redes, volúmenes ni contenedores preexistentes, que las cuatro subredes /29 dentro de 172.29.240.0/27 no se solapan con el host, VPN o daemon y que el puerto de loopback está disponible. Los rangos son una asignación exclusiva del laboratorio. Un solapamiento obliga a remapear conjuntamente las subredes, peers, listeners y expresiones antes de arrancar. Si el pool automático está agotado, añadir `-f deploy/lab-g2/compose.ipam.yml` y comprobar que el bloque auxiliar esté libre en el motor y el host. `G2_AUX_PREFIX` admite los primeros tres octetos de un bloque IPv4 /24 disponible. El overlay asigna trece redes /29 independientes dentro de ese bloque. Comparar entre sí los rangos efectivos de los cuatro tramos fijos, las trece redes auxiliares y el bridge Desktop antes de arrancar. Por ejemplo, los prefijos auxiliares 10.233.95 y 172.29.240 se superponen con los otros valores por defecto. Los cuatro tramos con ambos miembros fijos conservan sus /29 y no requieren `ip_range`. No activar perfiles adicionales. No confiar globalmente en la CA del laboratorio.

Comprobar recursos antes del arranque. En el mismo candidato de conciliación verificar la sintaxis efectiva de Caddy/Nginx, origen y esquema en cada servicio, pérdida de cabeceras externas, aislamiento del listener, acceso autorizado a cada base/cola y denegación entre segmentos ajenos. Repetir después de recrear cada proxy y comprobar los tres protocolos soportados por el cliente de prueba. Registrar sólo resultado, identificador sintético y metadatos técnicos. Retirar exclusivamente los recursos inventariados bajo el nombre único de este ensayo. La configuración declarada no demuestra filtrado efectivo de host ni recurso Azure.

En Docker Desktop, añadir `-f deploy/lab-g2/compose.desktop.yml` al final. El bridge `desktop_ingress` sólo admite a Caddy en este proyecto y Docker lo elige como ruta por defecto. Verificar que su subred esté libre o asignar una propia con `G2_DESKTOP_INGRESS_SUBNET`. Los puertos TCP/UDP siguen publicados en 127.0.0.1. Caddy mantiene su IP en la red interna `ingress` hacia Nginx. El bridge de Desktop admite salida NAT para Caddy. La configuración del laboratorio usa una CA interna y un único upstream privado. Un requisito de salida de red bloqueada para Caddy queda pendiente de un control de laboratorio específico. Desktop o NAT puede presentar una única IP de transporte en Caddy para varios clientes. La coincidencia del origen entre componentes demostraría continuidad de ese peer, pero no atribución individual a dispositivos externos. RutasConfig reenvía a servicios y no requiere iniciar una conexión desde Gateway al listener del portal. Las respuestas HTTP vuelven por la conexión ya iniciada por Nginx.

## Referencia stateful para validación futura

| Flujo | Decisión de referencia | Evidencia requerida |
|---|---|---|
| Tráfico de retorno de conexiones permitidas | Admitir estado establecido/relacionado | Respuesta HTTP/TLS y callbacks de mocks |
| Ingreso nuevo al host de laboratorio | Sólo loopback al puerto de Caddy | Publicación y alcance efectivo desde espacio de red ajeno |
| Acceso a base y broker | Sólo tramo de aplicación hacia su dependencia y retorno asociado | Salud y operaciones sintéticas en segmento propio, aislamiento de otros |
| Tráfico inválido y nuevas conexiones sin regla | Descartar según el backend inspeccionado | Métricas sanitizadas de decisión y preservación de healthchecks |
| Egress | Sólo redes internas y proveedores simulados. Objetivo pendiente para Caddy con Desktop. | Backend efectivo y conectividad de mocks sin salida externa |

La referencia no instala reglas en el host. Verificar backend Docker, tratamiento de FORWARD, IPv4/IPv6 y conservación del acceso administrativo antes de cualquier aplicación futura autorizada.
## Egreso Caddy acotado en el laboratorio

El helper `caddy-egress.sh` se aplica desde un contenedor efímero con sólo CAP_NET_ADMIN compartiendo el namespace de **Caddy del proyecto G2 verificado**. Requiere iptables e ip6tables. El runner debe establecer `G2_CADDY_UPSTREAM` en la IPv4 fija del listener Nginx con puerto 8080 y pasar esa misma IPv4 al helper. Contrastar el destino con la red `ingress` del proyecto y el listener efectivo. Instalar en un namespace nuevo antes de la carga y revalidar ambos saltos OUTPUT después de cada recreación de Caddy. Si falla cualquier familia, detener Caddy y marcar el ensayo incompleto.

Este perfil usa la CA interna y un upstream numérico. Autoriza el TCP a ese destino, las respuestas de conexiones establecidas y el healthcheck TLS local. DNS externo y ACME quedan fuera del permiso. El perfil no se aplica a un Caddy con ACME habilitado. La política se valida en el namespace del laboratorio y requiere activación por el runner.

## Perfiles optativos de cierre G2

`compose.mtls.yml` autentica Caddy a Nginx en el listener interno. Utiliza certificados separados por rol, CA emisoras distintas y el SAN DNS `portal.g2.test`. `G2_MTLS_CADDY_DIR` contiene exclusivamente `portal-ca.crt`, `caddy.crt` y `caddy.key`. `G2_MTLS_PORTAL_DIR` contiene `caddy-ca.crt`, `portal.crt` y `portal.key`. Preparar las claves de laboratorio en montajes de sólo lectura, legibles sólo por el usuario del servicio cuando el backend de montaje lo permita. Mantener las claves emisoras fuera de ambos contenedores. El healthcheck de Nginx sigue en loopback.

Bajo la política de egreso sin DNS, configurar `G2_CADDY_UPSTREAM` como `https://<IPv4-fija-Nginx>:8080` mediante el override efectivo del laboratorio. La comprobación TLS mantiene el SAN DNS configurado.

`compose.admission-observe.yml` activa los límites en modo observación en el API del portal. Usa el origen resuelto por Nginx desde el peer Caddy. El perfil registra la configuración y ejerce el contador, pero mantiene admitidas las solicitudes que sobrepasan sus umbrales. Los valores son los del ensayo anterior y requieren ajuste para NAT y carga real antes de usarse con rechazo.

El perfil de observación publica, en el log de acceso del contenedor Nginx, sólo los estados de `limit_req` y `limit_conn`. Para probar la señal reputacional, pasar al contenedor Gateway `G2_REPUTATION_OBSERVE=true` con procedencia canónica habilitada. `G2_REPUTATION_FIXTURE` usa entradas sintéticas `IP,PAIS,match|neutral` separadas por punto y coma. `G2_REPUTATION_TTL` admite una duración ISO-8601 de hasta una hora. La señal caduca y carece de efectos sobre la admisión. Sustituir la fixture y reiniciar el Gateway del laboratorio para actualizarla.

`compose.waf-observe.yml` incorpora Coraza con OWASP CRS como módulo de Caddy. Desde la raíz del repositorio, construir una imagen de laboratorio con `docker build -t <tag-local> deploy/lab-g2/waf` y pasar ese tag mediante `G2_WAF_CADDY_IMAGE`. El overlay usa exclusivamente esa imagen local. `DetectionOnly` deshabilita las interrupciones por coincidencia de reglas. Los errores de procesamiento del módulo aún pueden producir un error HTTP. La auditoría Coraza y los diagnósticos del módulo están excluidos del log operativo porque pueden incluir contenido de las solicitudes. Usar únicamente tráfico sintético en un ensayo instrumentado si se requieren contadores por regla. Para retirar el perfil, omitir el overlay y recrear Caddy con la configuración base del laboratorio.
