/*
 * Android's getaddrinfo() rejects AI_V4MAPPED, while Windows applications
 * commonly use AF_INET6 + AI_V4MAPPED with a dual-stack socket.  Provide the
 * Windows fallback for IPv4-only hosts by returning IPv4-mapped IPv6 results.
 *
 * Android also reports the machine hostname as "localhost", so applications
 * that discover their own address via getaddrinfo(gethostname()) - notably
 * Epic Online Services' P2P stack - resolve 127.0.0.1 and bind their gameplay
 * sockets to loopback, which breaks online multiplayer.  gethostname() is
 * interposed below to report the device's routable address instead.
 *
 * This shim is preloaded for every bionic launch.
 */

#define _GNU_SOURCE

#include <arpa/inet.h>
#include <dlfcn.h>
#include <errno.h>
#include <netdb.h>
#include <poll.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <time.h>
#include <unistd.h>

#define DNS_LOG(format, ...) \
    dprintf(STDERR_FILENO, "[GameNativeDNS %d] " format "\n", (int)getpid(), ##__VA_ARGS__)

typedef uint64_t android_net_handle_t;

/*
 * libandroid.so's resolver calls are thin wrappers over libnetd_client.so.
 * libandroid itself pulls in ~200 system libraries that resolve their own
 * dependencies through LD_LIBRARY_PATH, so they bind to imagefs libraries of
 * the same name and fail to link on some OEM builds (Samsung's libsqlite needs
 * BoringSSL's libcrypto, HyperOS's libjpeg-hyper needs the system libjpeg).
 * libnetd_client.so's own dependencies share no names with imagefs.
 */
static int (*res_network_query_fn)(unsigned, const char *, int, int, uint32_t);
static int (*res_network_result_fn)(int, int *, uint8_t *, size_t);
/*
 * Fallback when libnetd_client.so (a non-NDK platform library) cannot be
 * opened: the public NDK resolver in libandroid.so (API 29).  It is only
 * dlopen()ed in that case because of the linking problems described above.
 */
static int (*ndk_res_nquery_fn)(uint64_t, const char *, int, int, uint32_t);
static int (*ndk_res_nresult_fn)(int, int *, uint8_t *, size_t);
static pthread_once_t android_resolver_once = PTHREAD_ONCE_INIT;

int android_res_nquery(uint64_t network, const char *dname,
                       int ns_class, int ns_type, uint32_t flags);
int android_res_nresult(int fd, int *rcode, uint8_t *answer, size_t anslen);

static void resolve_ndk_resolver(void)
{
    void *handle = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
    void *query, *result;

    if (!handle)
    {
        DNS_LOG("dlopen(libandroid.so) failed: %s", dlerror());
        return;
    }

    /* dlsym() on the handle searches libandroid and its dependencies, not this
     * preloaded shim; still refuse our own exports to rule out recursion. */
    query = dlsym(handle, "android_res_nquery");
    result = dlsym(handle, "android_res_nresult");
    if (!query || !result ||
        query == (void *)android_res_nquery || result == (void *)android_res_nresult)
    {
        DNS_LOG("libandroid.so resolver symbols are unavailable");
        dlclose(handle);
        return;
    }
    ndk_res_nquery_fn = query;
    ndk_res_nresult_fn = result;
    DNS_LOG("using libandroid.so resolver fallback");
}

static void resolve_android_resolver(void)
{
    void *handle = dlopen("libnetd_client.so", RTLD_NOW | RTLD_LOCAL);

    if (!handle)
    {
        DNS_LOG("dlopen(libnetd_client.so) failed: %s", dlerror());
        resolve_ndk_resolver();
        return;
    }

    res_network_query_fn = dlsym(handle, "resNetworkQuery");
    res_network_result_fn = dlsym(handle, "resNetworkResult");
    if (!res_network_query_fn || !res_network_result_fn)
    {
        DNS_LOG("Android async resolver symbols are unavailable");
        res_network_query_fn = NULL;
        res_network_result_fn = NULL;
        resolve_ndk_resolver();
    }
}

static int android_resolver_available(void)
{
    pthread_once(&android_resolver_once, resolve_android_resolver);
    return (res_network_query_fn && res_network_result_fn) ||
           (ndk_res_nquery_fn && ndk_res_nresult_fn);
}

/*
 * Same behaviour as libandroid's versions.  Exported so Wine's Android dnsapi,
 * which looks these up with dlsym() on its own libandroid.so handle, still
 * finds them through the NULL (RTLD_DEFAULT) handle when that dlopen fails,
 * instead of calling a NULL pointer.
 */
int android_res_nquery(android_net_handle_t network, const char *dname,
                       int ns_class, int ns_type, uint32_t flags)
{
    pthread_once(&android_resolver_once, resolve_android_resolver);
    if (!res_network_query_fn)
    {
        if (ndk_res_nquery_fn) return ndk_res_nquery_fn(network, dname, ns_class, ns_type, flags);
        return -ENOSYS;
    }
    if (network && (uint32_t)network != 0xcafed00d) return -ENONET;
    return res_network_query_fn((unsigned)(network >> 32), dname, ns_class,
                                ns_type, flags);
}

int android_res_nresult(int fd, int *rcode, uint8_t *answer, size_t anslen)
{
    pthread_once(&android_resolver_once, resolve_android_resolver);
    if (!res_network_result_fn)
    {
        if (ndk_res_nresult_fn) return ndk_res_nresult_fn(fd, rcode, answer, anslen);
        return -ENOSYS;
    }
    return res_network_result_fn(fd, rcode, answer, anslen);
}

static int rcode_to_h_errno(int rcode)
{
    switch (rcode)
    {
        case 2:  return TRY_AGAIN;       /* SERVFAIL */
        case 3:  return HOST_NOT_FOUND;  /* NXDOMAIN */
        case 0:  return NO_DATA;
        default: return NO_RECOVERY;
    }
}

/*
 * Wine's dnsapi unixlib calls res_query().  Bionic exposes that legacy API,
 * but it does not reliably carry the Android application network context.
 * Route the query through Android's public asynchronous resolver instead.
 */
int res_query(const char *name, int dns_class, int type,
              unsigned char *answer, int answer_length)
{
    struct pollfd query_poll;
    int fd, poll_result, rcode = 0, result;

    if (!android_resolver_available())
    {
        h_errno = NO_RECOVERY;
        errno = ENOSYS;
        return -1;
    }

    fd = android_res_nquery(0, name, dns_class, type, 0);
    if (fd < 0)
    {
        h_errno = TRY_AGAIN;
        errno = -fd;
        DNS_LOG("android_res_nquery(%s, type=%d) failed: %d", name, type, fd);
        return -1;
    }

    query_poll.fd = fd;
    query_poll.events = POLLIN;
    query_poll.revents = 0;
    do
    {
        poll_result = poll(&query_poll, 1, 30000);
    } while (poll_result < 0 && errno == EINTR);

    if (poll_result <= 0)
    {
        int saved_errno = poll_result == 0 ? ETIMEDOUT : errno;
        close(fd);
        h_errno = TRY_AGAIN;
        errno = saved_errno;
        DNS_LOG("DNS query for %s timed out or poll failed: %d", name,
                saved_errno);
        return -1;
    }

    result = android_res_nresult(fd, &rcode, answer, (size_t)answer_length);
    if (result < 0 || rcode)
    {
        h_errno = result < 0 ? TRY_AGAIN : rcode_to_h_errno(rcode);
        if (result < 0) errno = -result;
        DNS_LOG("DNS result for %s failed: result=%d rcode=%d", name, result,
                rcode);
        return -1;
    }

    DNS_LOG("resolved %s type=%d (%d-byte reply)", name, type, result);
    return result;
}

struct mapped_result
{
    struct addrinfo *head;
    struct mapped_result *next;
};

static int (*next_getaddrinfo)(const char *, const char *, const struct addrinfo *,
                               struct addrinfo **);
static void (*next_freeaddrinfo)(struct addrinfo *);
static int (*next_gethostname)(char *, size_t);
static pthread_once_t resolver_once = PTHREAD_ONCE_INIT;
static pthread_mutex_t mapped_results_lock = PTHREAD_MUTEX_INITIALIZER;
static struct mapped_result *mapped_results;

static void resolve_next_symbols(void)
{
    next_getaddrinfo = dlsym(RTLD_NEXT, "getaddrinfo");
    next_freeaddrinfo = dlsym(RTLD_NEXT, "freeaddrinfo");
    next_gethostname = dlsym(RTLD_NEXT, "gethostname");
}

static int network_getaddrinfo(const char *node, const char *service,
                               const struct addrinfo *hints,
                               struct addrinfo **result)
{
    int ret = next_getaddrinfo(node, service, hints, result);

    if (node && (!hints || !(hints->ai_flags & AI_NUMERICHOST)))
        DNS_LOG("getaddrinfo(%s, family=%d, flags=0x%x) -> %d", node,
                hints ? hints->ai_family : AF_UNSPEC,
                hints ? hints->ai_flags : 0, ret);
    return ret;
}

static void free_mapped_list(struct addrinfo *head)
{
    while (head)
    {
        struct addrinfo *next = head->ai_next;
        free(head->ai_canonname);
        free(head->ai_addr);
        free(head);
        head = next;
    }
}

static int track_mapped_list(struct addrinfo *head)
{
    struct mapped_result *entry = malloc(sizeof(*entry));
    if (!entry) return EAI_MEMORY;

    entry->head = head;
    pthread_mutex_lock(&mapped_results_lock);
    entry->next = mapped_results;
    mapped_results = entry;
    pthread_mutex_unlock(&mapped_results_lock);
    return 0;
}

static int map_ipv4_results(const struct addrinfo *ipv4, struct addrinfo **result)
{
    struct addrinfo *head = NULL;
    struct addrinfo **tail = &head;

    for (; ipv4; ipv4 = ipv4->ai_next)
    {
        const struct sockaddr_in *source;
        struct sockaddr_in6 *address;
        struct addrinfo *entry;

        if (ipv4->ai_family != AF_INET ||
            ipv4->ai_addrlen < (socklen_t)sizeof(*source))
            continue;

        entry = calloc(1, sizeof(*entry));
        address = calloc(1, sizeof(*address));
        if (!entry || !address)
        {
            free(entry);
            free(address);
            free_mapped_list(head);
            return EAI_MEMORY;
        }

        source = (const struct sockaddr_in *)ipv4->ai_addr;
        address->sin6_family = AF_INET6;
        address->sin6_port = source->sin_port;
        address->sin6_addr.s6_addr[10] = 0xff;
        address->sin6_addr.s6_addr[11] = 0xff;
        memcpy(&address->sin6_addr.s6_addr[12], &source->sin_addr,
               sizeof(source->sin_addr));

        entry->ai_flags = ipv4->ai_flags;
        entry->ai_family = AF_INET6;
        entry->ai_socktype = ipv4->ai_socktype;
        entry->ai_protocol = ipv4->ai_protocol;
        entry->ai_addrlen = sizeof(*address);
        entry->ai_addr = (struct sockaddr *)address;
        if (ipv4->ai_canonname)
        {
            entry->ai_canonname = strdup(ipv4->ai_canonname);
            if (!entry->ai_canonname)
            {
                free_mapped_list(entry);
                free_mapped_list(head);
                return EAI_MEMORY;
            }
        }

        *tail = entry;
        tail = &entry->ai_next;
    }

    if (!head) return EAI_NONAME;
    if (track_mapped_list(head))
    {
        free_mapped_list(head);
        return EAI_MEMORY;
    }

    *result = head;
    return 0;
}

int getaddrinfo(const char *node, const char *service,
                const struct addrinfo *hints, struct addrinfo **result)
{
    struct addrinfo fallback_hints;
    struct addrinfo *ipv4 = NULL;
    int ret;

    pthread_once(&resolver_once, resolve_next_symbols);
    if (!next_getaddrinfo)
    {
        errno = ENOSYS;
        return EAI_SYSTEM;
    }

    if (hints && hints->ai_family != AF_INET6 &&
        (hints->ai_flags & (AI_V4MAPPED | AI_ALL)))
    {
        /*
         * WinSock accepts AI_V4MAPPED with AF_UNSPEC and simply ignores it.
         * Bionic instead rejects the whole request with EAI_BADFLAGS.
         */
        fallback_hints = *hints;
        fallback_hints.ai_flags &= ~(AI_V4MAPPED | AI_ALL);
        return network_getaddrinfo(node, service, &fallback_hints, result);
    }

    if (!hints || hints->ai_family != AF_INET6 ||
        !(hints->ai_flags & AI_V4MAPPED))
        return network_getaddrinfo(node, service, hints, result);

    fallback_hints = *hints;
    fallback_hints.ai_flags &= ~(AI_V4MAPPED | AI_ALL);

    /* Prefer a genuine IPv6 answer, as Windows does without AI_ALL. */
    ret = network_getaddrinfo(node, service, &fallback_hints, result);
    if (!ret) return 0;

    fallback_hints.ai_family = AF_INET;
    ret = network_getaddrinfo(node, service, &fallback_hints, &ipv4);
    if (ret) return ret;

    ret = map_ipv4_results(ipv4, result);
    next_freeaddrinfo(ipv4);
    return ret;
}

void freeaddrinfo(struct addrinfo *result)
{
    struct mapped_result **cursor;
    struct mapped_result *matched = NULL;

    pthread_once(&resolver_once, resolve_next_symbols);

    pthread_mutex_lock(&mapped_results_lock);
    for (cursor = &mapped_results; *cursor; cursor = &(*cursor)->next)
    {
        if ((*cursor)->head == result)
        {
            matched = *cursor;
            *cursor = matched->next;
            break;
        }
    }
    pthread_mutex_unlock(&mapped_results_lock);

    if (matched)
    {
        free_mapped_list(matched->head);
        free(matched);
    }
    else if (next_freeaddrinfo)
    {
        next_freeaddrinfo(result);
    }
}

/*
 * Applications poll gethostname(), and the substitution is the same address
 * every time, so the container log only needs to show it occasionally.  The
 * interval is per process and shared without a lock: a caller that races the
 * window can only add one duplicate line.
 */
#define DNS_REPORT_INTERVAL_SECONDS 30

static int (*next_connect)(int, const struct sockaddr *, socklen_t);
static int (*next_getsockopt)(int, int, int, void *, socklen_t *);
static pthread_once_t socket_once = PTHREAD_ONCE_INIT;

static void resolve_socket_symbols(void)
{
    next_connect = dlsym(RTLD_NEXT, "connect");
    next_getsockopt = dlsym(RTLD_NEXT, "getsockopt");
}

static int real_connect(int fd, const struct sockaddr *addr, socklen_t len)
{
    pthread_once(&socket_once, resolve_socket_symbols);
    if (!next_connect)
    {
        errno = ENOSYS;
        return -1;
    }
    return next_connect(fd, addr, len);
}

static void report_gethostname_override(uint32_t address, const char *hostname)
{
    static uint64_t last_report;
    struct timespec now;
    char text[INET_ADDRSTRLEN];

    if (!inet_ntop(AF_INET, &address, text, sizeof(text)))
        return;
    clock_gettime(CLOCK_MONOTONIC, &now);
    if (last_report != 0 && (uint64_t)now.tv_sec < last_report + DNS_REPORT_INTERVAL_SECONDS)
        return;
    last_report = (uint64_t)now.tv_sec;
    DNS_LOG("gethostname -> %s (hostname was %s)", text, hostname);
}

/*
 * Android's hostname is "localhost", which resolves to 127.0.0.1.  When that
 * is the answer, report the device's routable address instead: connecting a
 * UDP socket reveals the source address the kernel would use, without the
 * interface enumeration the app sandbox filters.  connect() on a datagram
 * socket sends no packets.  On any failure the real hostname is kept.
 */
int gethostname(char *name, size_t len)
{
    struct sockaddr_in probe;
    socklen_t probe_len = sizeof(probe);
    char address[INET_ADDRSTRLEN];
    int ret, fd;

    pthread_once(&resolver_once, resolve_next_symbols);
    if (!next_gethostname)
    {
        errno = ENOSYS;
        return -1;
    }

    ret = next_gethostname(name, len);
    if (ret != 0)
        return ret;
    if (strcmp(name, "localhost") != 0 && name[0] != '\0')
        return 0;

    fd = socket(AF_INET, SOCK_DGRAM, 0);
    if (fd < 0)
        return 0;

    memset(&probe, 0, sizeof(probe));
    probe.sin_family = AF_INET;
    probe.sin_port = htons(53);
    probe.sin_addr.s_addr = htonl(0x08080808); /* any routable destination */
    if (real_connect(fd, (const struct sockaddr *)&probe, sizeof(probe)) != 0 ||
        getsockname(fd, (struct sockaddr *)&probe, &probe_len) != 0)
    {
        close(fd);
        return 0;
    }
    close(fd);

    if (probe.sin_addr.s_addr == 0 ||
        (ntohl(probe.sin_addr.s_addr) >> 24) == 127)
        return 0;
    if (!inet_ntop(AF_INET, &probe.sin_addr, address, sizeof(address)))
        return 0;
    if (strlen(address) + 1 > len)
        return 0;

    report_gethostname_override(probe.sin_addr.s_addr, name[0] ? name : "(empty)");
    memcpy(name, address, strlen(address) + 1);
    return 0;
}

/*
 * Older WinSock applications (Black Ops II among them) resolve with
 * gethostbyname(), which Wine forwards to gethostbyname_r() and which
 * bypasses getaddrinfo() above.  Log those lookups, and when bionic's legacy
 * path fails, answer from getaddrinfo(), which carries the app's network.
 */
static int (*next_gethostbyname_r)(const char *, struct hostent *, char *,
                                   size_t, struct hostent **, int *);
static int (*next_gethostbyname2_r)(const char *, int, struct hostent *, char *,
                                    size_t, struct hostent **, int *);
static pthread_once_t hostent_once = PTHREAD_ONCE_INIT;
static void note_demonware_lookup(const char *name);

static void resolve_hostent_symbols(void)
{
    pthread_once(&resolver_once, resolve_next_symbols);
    next_gethostbyname_r = dlsym(RTLD_NEXT, "gethostbyname_r");
    next_gethostbyname2_r = dlsym(RTLD_NEXT, "gethostbyname2_r");
}

static int hostent_from_getaddrinfo(const char *name, int family,
                                    struct hostent *ret, char *buf,
                                    size_t buflen, struct hostent **result,
                                    int *h_errnop)
{
    struct addrinfo hints, *list = NULL, *ai;
    size_t addr_len = family == AF_INET6 ? 16 : 4;
    size_t name_len = strlen(name) + 1, count = 0, used, i;
    char **slots, *addrs;
    int rc;

    memset(&hints, 0, sizeof(hints));
    hints.ai_family = family;
    hints.ai_socktype = SOCK_STREAM;
    rc = next_getaddrinfo ? next_getaddrinfo(name, NULL, &hints, &list) : EAI_SYSTEM;
    if (rc)
    {
        *h_errnop = rc == EAI_AGAIN ? TRY_AGAIN : HOST_NOT_FOUND;
        return ENOENT;
    }
    for (ai = list; ai; ai = ai->ai_next)
        if (ai->ai_family == family) count++;

    used = (name_len + sizeof(char *) - 1) & ~(sizeof(char *) - 1);
    if (!count || used + (count + 2) * sizeof(char *) + count * addr_len > buflen)
    {
        next_freeaddrinfo(list);
        *h_errnop = count ? NO_RECOVERY : NO_DATA;
        return count ? ERANGE : ENOENT;
    }

    memcpy(buf, name, name_len);
    slots = (char **)(buf + used);
    addrs = (char *)(slots + count + 2);
    slots[0] = NULL; /* aliases */
    for (ai = list, i = 0; ai; ai = ai->ai_next)
    {
        if (ai->ai_family != family) continue;
        if (family == AF_INET)
            memcpy(addrs + i * addr_len,
                   &((struct sockaddr_in *)ai->ai_addr)->sin_addr, addr_len);
        else
            memcpy(addrs + i * addr_len,
                   &((struct sockaddr_in6 *)ai->ai_addr)->sin6_addr, addr_len);
        slots[1 + i] = addrs + i * addr_len;
        i++;
    }
    slots[1 + count] = NULL;
    next_freeaddrinfo(list);

    ret->h_name = buf;
    ret->h_aliases = slots;
    ret->h_addrtype = family;
    ret->h_length = (int)addr_len;
    ret->h_addr_list = slots + 1;
    *result = ret;
    return 0;
}

static int lookup_hostent(const char *name, int family, struct hostent *ret,
                          char *buf, size_t buflen, struct hostent **result,
                          int *h_errnop)
{
    int rc = -1, err = 0;

    pthread_once(&hostent_once, resolve_hostent_symbols);
    note_demonware_lookup(name);
    *result = NULL;
    if (family == AF_INET && next_gethostbyname_r)
        rc = next_gethostbyname_r(name, ret, buf, buflen, result, &err);
    else if (next_gethostbyname2_r)
        rc = next_gethostbyname2_r(name, family, ret, buf, buflen, result, &err);

    if (rc == 0 && *result)
    {
        DNS_LOG("gethostbyname(%s, family=%d) -> ok", name, family);
        return 0;
    }
    if (rc == ERANGE)
    {
        *h_errnop = err;
        return rc;
    }

    rc = hostent_from_getaddrinfo(name, family, ret, buf, buflen, result,
                                  h_errnop);
    DNS_LOG("gethostbyname(%s, family=%d) failed (h_errno=%d); getaddrinfo fallback -> %d",
            name, family, err, rc);
    return rc;
}

int gethostbyname_r(const char *name, struct hostent *ret, char *buf,
                    size_t buflen, struct hostent **result, int *h_errnop)
{
    return lookup_hostent(name, AF_INET, ret, buf, buflen, result, h_errnop);
}

int gethostbyname2_r(const char *name, int family, struct hostent *ret,
                     char *buf, size_t buflen, struct hostent **result,
                     int *h_errnop)
{
    return lookup_hostent(name, family, ret, buf, buflen, result, h_errnop);
}

static __thread struct hostent tls_hostent;
static __thread char tls_hostent_buf[2048];

struct hostent *gethostbyname2(const char *name, int family)
{
    struct hostent *result;
    int err = 0;

    if (lookup_hostent(name, family, &tls_hostent, tls_hostent_buf,
                       sizeof(tls_hostent_buf), &result, &err) || !result)
    {
        h_errno = err ? err : HOST_NOT_FOUND;
        return NULL;
    }
    return result;
}

struct hostent *gethostbyname(const char *name)
{
    return gethostbyname2(name, AF_INET);
}

/*
 * Outgoing connections, for diagnosing games that resolve their online
 * service but never get in.  Loopback is skipped (wineserver, X11, Steam IPC)
 * and the number of lines is capped per process.
 */
#define SOCKET_LOG_LIMIT 300
static int socket_log_count;

static int format_peer(const struct sockaddr *addr, char *out, size_t len)
{
    char host[INET6_ADDRSTRLEN];

    if (!addr) return -1;
    if (addr->sa_family == AF_INET)
    {
        const struct sockaddr_in *in = (const struct sockaddr_in *)addr;
        if ((ntohl(in->sin_addr.s_addr) >> 24) == 127) return -1;
        inet_ntop(AF_INET, &in->sin_addr, host, sizeof(host));
        snprintf(out, len, "%s:%u", host, ntohs(in->sin_port));
        return 0;
    }
    if (addr->sa_family == AF_INET6)
    {
        const struct sockaddr_in6 *in6 = (const struct sockaddr_in6 *)addr;
        if (IN6_IS_ADDR_LOOPBACK(&in6->sin6_addr) ||
            (IN6_IS_ADDR_V4MAPPED(&in6->sin6_addr) && in6->sin6_addr.s6_addr[12] == 127))
            return -1;
        inet_ntop(AF_INET6, &in6->sin6_addr, host, sizeof(host));
        snprintf(out, len, "[%s]:%u", host, ntohs(in6->sin6_port));
        return 0;
    }
    return -1;
}

static int socket_log_allowed(void)
{
    return __atomic_fetch_add(&socket_log_count, 1, __ATOMIC_RELAXED) < SOCKET_LOG_LIMIT;
}

/*
 * Black Ops II logs in to Demonware (TCP 3074) right after looking the host up.
 * When it connected ~0.5 s after the lookup the server reset the connection;
 * the run that got in connected 3.5 s after it.  Hold Demonware connections
 * until 5 s after the process first resolved a *.demonware.net host.  (Timing
 * from process start did not work: FEX and Wine start the process seconds
 * before the game runs, so the hold never triggered.)
 */
#define DEMONWARE_PORT 3074
#define DEMONWARE_HOLD_MS 5000
static struct timespec demonware_lookup;
static int demonware_looked_up;

static void note_demonware_lookup(const char *name)
{
    size_t len, suffix = sizeof(".demonware.net") - 1;

    if (!name || __atomic_load_n(&demonware_looked_up, __ATOMIC_ACQUIRE))
        return;
    len = strlen(name);
    if (len <= suffix || strcasecmp(name + len - suffix, ".demonware.net") != 0)
        return;
    clock_gettime(CLOCK_MONOTONIC, &demonware_lookup);
    __atomic_store_n(&demonware_looked_up, 1, __ATOMIC_RELEASE);
}

static void hold_early_demonware(const struct sockaddr *addr)
{
    struct timespec now, wait;
    int64_t age_ms;
    unsigned port;

    if (!addr || (addr->sa_family != AF_INET && addr->sa_family != AF_INET6))
        return;
    port = ntohs(addr->sa_family == AF_INET
                     ? ((const struct sockaddr_in *)addr)->sin_port
                     : ((const struct sockaddr_in6 *)addr)->sin6_port);
    if (port != DEMONWARE_PORT)
        return;
    if (!__atomic_load_n(&demonware_looked_up, __ATOMIC_ACQUIRE))
    {
        /* The lookup went another way (or another library copy saw it): hold the first one. */
        static int held_without_lookup;
        if (__atomic_exchange_n(&held_without_lookup, 1, __ATOMIC_ACQ_REL))
            return;
        DNS_LOG("holding Demonware login %d ms (no lookup seen)", DEMONWARE_HOLD_MS);
        wait.tv_sec = DEMONWARE_HOLD_MS / 1000;
        wait.tv_nsec = 0;
        while (nanosleep(&wait, &wait) != 0 && errno == EINTR)
            ;
        return;
    }
    clock_gettime(CLOCK_MONOTONIC, &now);
    age_ms = (int64_t)(now.tv_sec - demonware_lookup.tv_sec) * 1000 +
             (now.tv_nsec - demonware_lookup.tv_nsec) / 1000000;
    if (age_ms >= DEMONWARE_HOLD_MS)
        return;
    DNS_LOG("holding Demonware login %lld ms (%lld ms after the lookup)",
            (long long)(DEMONWARE_HOLD_MS - age_ms), (long long)age_ms);
    wait.tv_sec = (DEMONWARE_HOLD_MS - age_ms) / 1000;
    wait.tv_nsec = ((DEMONWARE_HOLD_MS - age_ms) % 1000) * 1000000;
    while (nanosleep(&wait, &wait) != 0 && errno == EINTR)
        ;
}

/*
 * Traffic on Demonware sockets (bytes each way, errors), to see whether the
 * login request goes out whole and what, if anything, the server answers
 * before it resets the connection.
 */
#define DW_FDS 16
static int dw_fds[DW_FDS];
static int dw_count;
static int dw_log_left = 200;

static void track_demonware_fd(int fd, const struct sockaddr *addr)
{
    int i;

    if (!addr || (addr->sa_family != AF_INET && addr->sa_family != AF_INET6))
        return;
    if (ntohs(addr->sa_family == AF_INET ? ((const struct sockaddr_in *)addr)->sin_port
                                         : ((const struct sockaddr_in6 *)addr)->sin6_port) != DEMONWARE_PORT)
        return;
    for (i = 0; i < DW_FDS; i++)
        if (__atomic_load_n(&dw_fds[i], __ATOMIC_RELAXED) == 0)
        {
            __atomic_store_n(&dw_fds[i], fd + 1, __ATOMIC_RELAXED);
            __atomic_add_fetch(&dw_count, 1, __ATOMIC_RELEASE);
            return;
        }
}

static int is_demonware_fd(int fd)
{
    int i;

    if (!__atomic_load_n(&dw_count, __ATOMIC_ACQUIRE))
        return 0;
    for (i = 0; i < DW_FDS; i++)
        if (__atomic_load_n(&dw_fds[i], __ATOMIC_RELAXED) == fd + 1)
            return 1;
    return 0;
}

static void untrack_demonware_fd(int fd)
{
    int i;

    for (i = 0; i < DW_FDS; i++)
        if (__atomic_load_n(&dw_fds[i], __ATOMIC_RELAXED) == fd + 1)
        {
            __atomic_store_n(&dw_fds[i], 0, __ATOMIC_RELAXED);
            __atomic_sub_fetch(&dw_count, 1, __ATOMIC_RELEASE);
        }
}

static void log_demonware_io(const char *op, int fd, ssize_t ret, int err)
{
    if (__atomic_sub_fetch(&dw_log_left, 1, __ATOMIC_RELAXED) < 0)
        return;
    if (ret < 0)
        DNS_LOG("demonware %s(fd=%d) -> -1 %s", op, fd, strerror(err));
    else
        DNS_LOG("demonware %s(fd=%d) -> %zd bytes", op, fd, ret);
}

#define DW_IO_HOOK(name, ret_t, params, args, fdarg)                          \
    ret_t name params                                                         \
    {                                                                         \
        static ret_t (*next) params;                                          \
        ret_t ret;                                                            \
        int saved;                                                            \
        if (!next) next = dlsym(RTLD_NEXT, #name);                            \
        if (!next) { errno = ENOSYS; return -1; }                             \
        ret = next args;                                                      \
        if (is_demonware_fd(fdarg))                                           \
        {                                                                     \
            saved = errno;                                                    \
            if (!(ret < 0 && (saved == EAGAIN || saved == EWOULDBLOCK)))      \
                log_demonware_io(#name, fdarg, (ssize_t)ret, saved);          \
            errno = saved;                                                    \
        }                                                                     \
        return ret;                                                           \
    }

DW_IO_HOOK(send, ssize_t, (int fd, const void *buf, size_t len, int flags), (fd, buf, len, flags), fd)
DW_IO_HOOK(recv, ssize_t, (int fd, void *buf, size_t len, int flags), (fd, buf, len, flags), fd)
DW_IO_HOOK(sendto, ssize_t, (int fd, const void *buf, size_t len, int flags, const struct sockaddr *a, socklen_t al), (fd, buf, len, flags, a, al), fd)
DW_IO_HOOK(recvfrom, ssize_t, (int fd, void *buf, size_t len, int flags, struct sockaddr *a, socklen_t *al), (fd, buf, len, flags, a, al), fd)
DW_IO_HOOK(sendmsg, ssize_t, (int fd, const struct msghdr *m, int flags), (fd, m, flags), fd)
DW_IO_HOOK(recvmsg, ssize_t, (int fd, struct msghdr *m, int flags), (fd, m, flags), fd)

int close(int fd)
{
    static int (*next_close)(int);

    if (!next_close) next_close = dlsym(RTLD_NEXT, "close");
    if (!next_close) { errno = ENOSYS; return -1; }
    if (is_demonware_fd(fd))
    {
        if (__atomic_sub_fetch(&dw_log_left, 1, __ATOMIC_RELAXED) >= 0)
            DNS_LOG("demonware close(fd=%d)", fd);
        untrack_demonware_fd(fd);
    }
    return next_close(fd);
}

int connect(int fd, const struct sockaddr *addr, socklen_t len)
{
    char peer[INET6_ADDRSTRLEN + 16];
    int type = 0, ret, saved;
    socklen_t type_len = sizeof(type);

    hold_early_demonware(addr);
    ret = real_connect(fd, addr, len);
    track_demonware_fd(fd, addr);
    saved = errno;
    if (format_peer(addr, peer, sizeof(peer)) == 0 && socket_log_allowed())
    {
        if (next_getsockopt)
            next_getsockopt(fd, SOL_SOCKET, SO_TYPE, &type, &type_len);
        DNS_LOG("connect(fd=%d, %s, %s) -> %d%s%s", fd, peer,
                type == SOCK_DGRAM ? "udp" : "tcp", ret,
                ret ? " " : "", ret ? strerror(saved) : "");
    }
    errno = saved;
    return ret;
}

/* A non-blocking connect() reports its outcome later through SO_ERROR. */
int getsockopt(int fd, int level, int name, void *value, socklen_t *len)
{
    int ret;

    pthread_once(&socket_once, resolve_socket_symbols);
    if (!next_getsockopt)
    {
        errno = ENOSYS;
        return -1;
    }
    ret = next_getsockopt(fd, level, name, value, len);
    if (!ret && level == SOL_SOCKET && name == SO_ERROR && value &&
        *(int *)value && socket_log_allowed())
        DNS_LOG("connect result (fd=%d): %s", fd, strerror(*(int *)value));
    return ret;
}
