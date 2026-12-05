/*
 * termux-tproxy-relay.c - Lightweight transparent TCP relay for Android iptables REDIRECT.
 * Reads SO_ORIGINAL_DST and forwards traffic through upstream HTTP CONNECT or SOCKS5 proxy
 * (e.g., DataImpulse http://user:pass@gw.dataimpulse.com:823).
 */
#include <arpa/inet.h>
#include <errno.h>
#include <linux/netfilter_ipv4.h>
#include <netdb.h>
#include <netinet/in.h>
#include <pthread.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/select.h>
#include <sys/socket.h>
#include <unistd.h>

typedef struct {
    int is_socks5;
    char host[256];
    int port;
    char user[128];
    char pass[128];
} proxy_cfg_t;

static proxy_cfg_t g_proxy;

static int b64_encode(const unsigned char *in, int len, char *out) {
    static const char tbl[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    int i = 0, j = 0;
    while (i < len) {
        int rem = len - i;
        uint32_t a = in[i++];
        uint32_t b = rem > 1 ? in[i++] : 0;
        uint32_t c = rem > 2 ? in[i++] : 0;
        uint32_t triple = (a << 16) | (b << 8) | c;
        out[j++] = tbl[(triple >> 18) & 0x3F];
        out[j++] = tbl[(triple >> 12) & 0x3F];
        out[j++] = rem > 1 ? tbl[(triple >> 6) & 0x3F] : '=';
        out[j++] = rem > 2 ? tbl[triple & 0x3F] : '=';
    }
    out[j] = '\0';
    return j;
}

static int parse_proxy_url(const char *url, proxy_cfg_t *cfg) {
    memset(cfg, 0, sizeof(*cfg));
    const char *p = url;
    if (strncmp(p, "socks5://", 9) == 0) {
        cfg->is_socks5 = 1;
        p += 9;
    } else if (strncmp(p, "http://", 7) == 0) {
        cfg->is_socks5 = 0;
        p += 7;
    } else if (strncmp(p, "https://", 8) == 0) {
        cfg->is_socks5 = 0;
        p += 8;
    }
    const char *at = strchr(p, '@');
    if (at) {
        char creds[256];
        size_t clen = (size_t)(at - p);
        if (clen >= sizeof(creds)) clen = sizeof(creds) - 1;
        memcpy(creds, p, clen);
        creds[clen] = '\0';
        char *colon = strchr(creds, ':');
        if (colon) {
            *colon = '\0';
            snprintf(cfg->user, sizeof(cfg->user), "%s", creds);
            snprintf(cfg->pass, sizeof(cfg->pass), "%s", colon + 1);
        } else {
            snprintf(cfg->user, sizeof(cfg->user), "%s", creds);
        }
        p = at + 1;
    }
    char hostport[300];
    snprintf(hostport, sizeof(hostport), "%s", p);
    char *slash = strchr(hostport, '/');
    if (slash) *slash = '\0';
    char *colon = strrchr(hostport, ':');
    if (!colon) return -1;
    *colon = '\0';
    snprintf(cfg->host, sizeof(cfg->host), "%s", hostport);
    cfg->port = atoi(colon + 1);
    return (cfg->host[0] && cfg->port > 0) ? 0 : -1;
}

static int connect_upstream(void) {
    struct sockaddr_in direct_addr;
    memset(&direct_addr, 0, sizeof(direct_addr));
    direct_addr.sin_family = AF_INET;
    direct_addr.sin_port = htons((uint16_t)g_proxy.port);
    if (inet_pton(AF_INET, g_proxy.host, &direct_addr.sin_addr) == 1) {
        int s = socket(AF_INET, SOCK_STREAM, 0);
        if (s < 0) return -1;
        struct timeval tv = {10, 0};
        setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
        setsockopt(s, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
        if (connect(s, (struct sockaddr *)&direct_addr, sizeof(direct_addr)) == 0) return s;
        close(s);
        return -1;
    }
    struct addrinfo hints, *res = NULL, *rp;
    memset(&hints, 0, sizeof(hints));
    hints.ai_family = AF_INET;
    hints.ai_socktype = SOCK_STREAM;
    char port_str[16];
    snprintf(port_str, sizeof(port_str), "%d", g_proxy.port);
    if (getaddrinfo(g_proxy.host, port_str, &hints, &res) != 0) return -1;
    int s = -1;
    for (rp = res; rp != NULL; rp = rp->ai_next) {
        s = socket(rp->ai_family, rp->ai_socktype, rp->ai_protocol);
        if (s < 0) continue;
        struct timeval tv = {10, 0};
        setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
        setsockopt(s, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
        if (connect(s, rp->ai_addr, rp->ai_addrlen) == 0) break;
        close(s);
        s = -1;
    }
    freeaddrinfo(res);
    return s;
}

static int handshake_http(int ufd, const char *dst_ip, int dst_port) {
    char req[1024];
    if (g_proxy.user[0]) {
        char raw[280], b64[512];
        snprintf(raw, sizeof(raw), "%s:%s", g_proxy.user, g_proxy.pass);
        b64_encode((const unsigned char *)raw, (int)strlen(raw), b64);
        snprintf(req, sizeof(req),
            "CONNECT %s:%d HTTP/1.1\r\nHost: %s:%d\r\nProxy-Authorization: Basic %s\r\n\r\n",
            dst_ip, dst_port, dst_ip, dst_port, b64);
    } else {
        snprintf(req, sizeof(req),
            "CONNECT %s:%d HTTP/1.1\r\nHost: %s:%d\r\n\r\n",
            dst_ip, dst_port, dst_ip, dst_port);
    }
    if (send(ufd, req, strlen(req), 0) <= 0) return -1;
    char resp[2048];
    int total = 0;
    while (total < (int)sizeof(resp) - 1) {
        int n = (int)recv(ufd, resp + total, sizeof(resp) - 1 - total, 0);
        if (n <= 0) return -1;
        total += n;
        resp[total] = '\0';
        if (strstr(resp, "\r\n\r\n") != NULL) break;
    }
    return (strstr(resp, " 200 ") != NULL) ? 0 : -1;
}

static int handshake_socks5(int ufd, struct in_addr dst_addr, uint16_t dst_port_net) {
    unsigned char greet[4] = {0x05, 0x01, 0x00, 0x00};
    if (g_proxy.user[0]) {
        greet[1] = 0x02;
        greet[2] = 0x00;
        greet[3] = 0x02;
        if (send(ufd, greet, 4, 0) != 4) return -1;
    } else {
        if (send(ufd, greet, 3, 0) != 3) return -1;
    }
    unsigned char gresp[2];
    if (recv(ufd, gresp, 2, MSG_WAITALL) != 2 || gresp[0] != 0x05) return -1;
    if (gresp[1] == 0x02) {
        size_t ulen = strlen(g_proxy.user), plen = strlen(g_proxy.pass);
        unsigned char auth[300];
        auth[0] = 0x01;
        auth[1] = (unsigned char)ulen;
        memcpy(auth + 2, g_proxy.user, ulen);
        auth[2 + ulen] = (unsigned char)plen;
        memcpy(auth + 3 + ulen, g_proxy.pass, plen);
        if (send(ufd, auth, 3 + ulen + plen, 0) <= 0) return -1;
        unsigned char aresp[2];
        if (recv(ufd, aresp, 2, MSG_WAITALL) != 2 || aresp[1] != 0x00) return -1;
    } else if (gresp[1] != 0x00) {
        return -1;
    }
    unsigned char req[10];
    req[0] = 0x05; req[1] = 0x01; req[2] = 0x00; req[3] = 0x01;
    memcpy(req + 4, &dst_addr.s_addr, 4);
    memcpy(req + 8, &dst_port_net, 2);
    if (send(ufd, req, 10, 0) != 10) return -1;
    unsigned char rresp[10];
    if (recv(ufd, rresp, 10, MSG_WAITALL) != 10 || rresp[1] != 0x00) return -1;
    return 0;
}

static void *handle_client(void *arg) {
    int cfd = *(int *)arg;
    free(arg);

    struct sockaddr_in orig;
    socklen_t olen = sizeof(orig);
    if (getsockopt(cfd, SOL_IP, SO_ORIGINAL_DST, &orig, &olen) != 0) {
        fprintf(stderr, "SO_ORIGINAL_DST failed: %d\n", errno); fflush(stderr);
        close(cfd);
        return NULL;
    }
    char dst_ip[INET_ADDRSTRLEN];
    inet_ntop(AF_INET, &orig.sin_addr, dst_ip, sizeof(dst_ip));
    int dst_port = ntohs(orig.sin_port);

    int ufd = connect_upstream();
    if (ufd < 0) { fprintf(stderr, "connect_upstream failed to %s:%d (errno=%d)\n", g_proxy.host, g_proxy.port, errno); fflush(stderr); close(cfd); return NULL; }

    int ok = g_proxy.is_socks5
        ? handshake_socks5(ufd, orig.sin_addr, orig.sin_port)
        : handshake_http(ufd, dst_ip, dst_port);
    if (ok != 0) {
        fprintf(stderr, "handshake failed for %s:%d\n", dst_ip, dst_port); fflush(stderr);
        close(ufd);
        close(cfd);
        return NULL;
    }

    struct timeval tv_none = {0, 0};
    setsockopt(ufd, SOL_SOCKET, SO_RCVTIMEO, &tv_none, sizeof(tv_none));
    setsockopt(ufd, SOL_SOCKET, SO_SNDTIMEO, &tv_none, sizeof(tv_none));

    char buf[16384];
    while (1) {
        fd_set rfds;
        FD_ZERO(&rfds);
        FD_SET(cfd, &rfds);
        FD_SET(ufd, &rfds);
        int maxfd = (cfd > ufd ? cfd : ufd) + 1;
        if (select(maxfd, &rfds, NULL, NULL, NULL) <= 0) break;
        if (FD_ISSET(cfd, &rfds)) {
            ssize_t n = recv(cfd, buf, sizeof(buf), 0);
            if (n <= 0 || send(ufd, buf, (size_t)n, 0) <= 0) break;
        }
        if (FD_ISSET(ufd, &rfds)) {
            ssize_t n = recv(ufd, buf, sizeof(buf), 0);
            if (n <= 0 || send(cfd, buf, (size_t)n, 0) <= 0) break;
        }
    }
    close(ufd);
    close(cfd);
    return NULL;
}

int main(int argc, char **argv) {
    if (argc < 3) {
        fprintf(stderr, "Usage: termux-tproxy-relay <listen_port> <http://[u:p@]host:port | socks5://[u:p@]host:port>\n");
        return 1;
    }
    signal(SIGPIPE, SIG_IGN);
    int listen_port = atoi(argv[1]);
    if (parse_proxy_url(argv[2], &g_proxy) != 0) {
        fprintf(stderr, "Invalid proxy URL\n");
        return 1;
    }
    int lfd = socket(AF_INET, SOCK_STREAM, 0);
    int opt = 1;
    setsockopt(lfd, SOL_SOCKET, SO_REUSEADDR, &opt, sizeof(opt));
    struct sockaddr_in addr = {0};
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_ANY);
    addr.sin_port = htons((uint16_t)listen_port);
    if (bind(lfd, (struct sockaddr *)&addr, sizeof(addr)) != 0 || listen(lfd, 128) != 0) {
        perror("bind/listen");
        return 2;
    }
    while (1) {
        int *cfd = malloc(sizeof(int));
        if (!cfd) continue;
        *cfd = accept(lfd, NULL, NULL);
        if (*cfd < 0) { free(cfd); continue; }
        pthread_t tid;
        pthread_attr_t attr;
        pthread_attr_init(&attr);
        pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
        if (pthread_create(&tid, &attr, handle_client, cfd) != 0) {
            close(*cfd);
            free(cfd);
        }
        pthread_attr_destroy(&attr);
    }
    return 0;
}
