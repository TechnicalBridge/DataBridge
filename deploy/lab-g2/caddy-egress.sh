# Aplicar sólo dentro del espacio de red de Caddy del laboratorio.
# Requiere iptables e ip6tables. El autorizador de Docker verifica el contenedor.
set -eu

portal=${1:?Indicar IPv4 fija del listener Nginx}
case "$portal" in
    *[!0-9.]*|'' ) exit 2 ;;
esac

# El cliente regresa por conexiones establecidas (TCP y QUIC). El upstream
# fijo no requiere DNS ni ACME. Ambos quedan fuera del permiso en este perfil.
iptables-restore --noflush <<EOF
*filter
:DB_G2_CADDY_OUT - [0:0]
-F DB_G2_CADDY_OUT
-A DB_G2_CADDY_OUT -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT
-A DB_G2_CADDY_OUT -d 127.0.0.1/32 -p tcp --dport 8443 -j ACCEPT
-A DB_G2_CADDY_OUT -d $portal/32 -p tcp --dport 8080 -m conntrack --ctstate NEW -j ACCEPT
-A DB_G2_CADDY_OUT -j REJECT
COMMIT
EOF
iptables -C OUTPUT -j DB_G2_CADDY_OUT 2>/dev/null || iptables -I OUTPUT 1 -j DB_G2_CADDY_OUT

ip6tables-restore --noflush <<'EOF'
*filter
:DB_G2_CADDY_OUT - [0:0]
-F DB_G2_CADDY_OUT
-A DB_G2_CADDY_OUT -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT
-A DB_G2_CADDY_OUT -d ::1/128 -p tcp --dport 8443 -j ACCEPT
-A DB_G2_CADDY_OUT -j REJECT
COMMIT
EOF
ip6tables -C OUTPUT -j DB_G2_CADDY_OUT 2>/dev/null || ip6tables -I OUTPUT 1 -j DB_G2_CADDY_OUT
