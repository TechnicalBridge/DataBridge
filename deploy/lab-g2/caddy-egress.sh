# Aplicar sólo dentro del espacio de red de Caddy del laboratorio.
# Requiere iptables e ip6tables. El autorizador de Docker verifica el contenedor.
set -eu

portal=${1:?Indicar IPv4 fija del listener Nginx}
case "$portal" in
    *[!0-9.]*|'' ) exit 2 ;;
esac

# El cliente regresa por conexiones establecidas (TCP y QUIC). El upstream
# fijo no requiere DNS ni ACME. Ambos quedan fuera del permiso en este perfil.
dir=$(mktemp -d)
trap 'rm -f "$dir/ipv4" "$dir/ipv6"; rmdir "$dir"' EXIT
cat >"$dir/ipv4" <<EOF
*filter
:DB_G2_CADDY_OUT - [0:0]
-F DB_G2_CADDY_OUT
-A DB_G2_CADDY_OUT -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT
-A DB_G2_CADDY_OUT -o lo -d 127.0.0.1/32 -p tcp --dport 8443 -j ACCEPT
-A DB_G2_CADDY_OUT -d $portal/32 -p tcp --dport 8080 -m conntrack --ctstate NEW -j ACCEPT
-A DB_G2_CADDY_OUT -j REJECT
COMMIT
EOF


cat >"$dir/ipv6" <<'EOF'
*filter
:DB_G2_CADDY_OUT - [0:0]
-F DB_G2_CADDY_OUT
-A DB_G2_CADDY_OUT -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT
-A DB_G2_CADDY_OUT -o lo -d ::1/128 -p tcp --dport 8443 -j ACCEPT
-A DB_G2_CADDY_OUT -j REJECT
COMMIT
EOF
for binary in iptables ip6tables; do
    first=$("$binary" -S OUTPUT | sed -n '2p')
    if "$binary" -C OUTPUT -j DB_G2_CADDY_OUT 2>/dev/null &&
       [ "$first" != '-A OUTPUT -j DB_G2_CADDY_OUT' ]; then
        exit 3
    fi
done
iptables-restore --test --noflush <"$dir/ipv4"
ip6tables-restore --test --noflush <"$dir/ipv6"
iptables-restore --noflush <"$dir/ipv4"
ip6tables-restore --noflush <"$dir/ipv6"
for binary in iptables ip6tables; do
    if ! "$binary" -C OUTPUT -j DB_G2_CADDY_OUT 2>/dev/null; then
        "$binary" -I OUTPUT 1 -j DB_G2_CADDY_OUT
    fi
    [ "$("$binary" -S OUTPUT | sed -n '2p')" = '-A OUTPUT -j DB_G2_CADDY_OUT' ]
done
