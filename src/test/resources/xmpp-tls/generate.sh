#!/bin/bash
# Makes the test certificates of XmppTlsSettingsTest (test data only, valid for 100 years).
# usage: src/test/resources/xmpp-tls/generate.sh
set -eu
cd "$(dirname "$0")"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
days=36500

ca() {
    openssl req -x509 -new -newkey rsa:2048 -nodes -sha256 -days $days -subj "/CN=$2" \
        -addext "basicConstraints=critical,CA:TRUE" -addext "keyUsage=critical,keyCertSign,cRLSign" \
        -keyout "$work/$1.key" -out "$1.pem" 2>/dev/null
}

# leaf <file> <subject> [<subjectAltName>]: a certificate of ca.pem
leaf() {
    openssl req -new -newkey rsa:2048 -nodes -subj "$2" -keyout "$work/$1.key" -out "$work/$1.csr" 2>/dev/null
    {
        echo "basicConstraints=critical,CA:FALSE"
        echo "extendedKeyUsage=serverAuth"
        [ -n "${3:-}" ] && echo "subjectAltName=$3"
    } > "$work/$1.ext"
    openssl x509 -req -in "$work/$1.csr" -CA ca.pem -CAkey "$work/ca.key" -set_serial "0x$(openssl rand -hex 16)" \
        -sha256 -days $days -extfile "$work/$1.ext" -out "$1.pem" 2>/dev/null
}

ca ca "Lider CA test"
ca other-ca "Lider CA test other"
leaf server "/CN=im.liderahenk.org" "DNS:im.liderahenk.org,IP:192.0.2.10"
leaf wildcard "/CN=kurum.example" "DNS:*.kurum.example"
leaf wildcard-tld "/CN=org" "DNS:*.org"
leaf cn-only "/CN=im.liderahenk.org"
openssl pkcs12 -export -inkey "$work/server.key" -in server.pem -certfile ca.pem -name server \
    -passout pass:test -out server.p12
