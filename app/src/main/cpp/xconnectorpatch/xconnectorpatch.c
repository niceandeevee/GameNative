#include <jni.h>
#include <android/log.h>
#include <errno.h>
#include <stdbool.h>
#include <string.h>
#include <sys/epoll.h>
#include <sys/eventfd.h>
#include <sys/poll.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <sys/un.h>
#include <unistd.h>

#define LOG_TAG "XConnectorPatch"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)
#define MAX_EVENTS 10
#define MAX_TRACKED_FDS 1024

typedef struct {
    int fd;
    bool open;
} FdTracker;

/* Some phones let apps write core files: a game that crashed left 1 GB in its folder. Loaded before the first program
 * is started, which inherits this. */
JNIEXPORT jint JNICALL
JNI_OnLoad(JavaVM *vm, void *reserved) {
    struct rlimit limit;
    if (getrlimit(RLIMIT_CORE, &limit) == 0 && limit.rlim_cur != 0) {
        limit.rlim_cur = 0;
        if (setrlimit(RLIMIT_CORE, &limit) == 0) LOGD("core files off");
    }
    return JNI_VERSION_1_6;
}

static FdTracker fdTracking[MAX_TRACKED_FDS] = {0};

static void trackFd(int fd) {
    if (fd < 0) {
        return;
    }

    for (int i = 0; i < MAX_TRACKED_FDS; i++) {
        if (fdTracking[i].open && fdTracking[i].fd == fd) {
            return;
        }
    }

    for (int i = 0; i < MAX_TRACKED_FDS; i++) {
        if (!fdTracking[i].open) {
            fdTracking[i].fd = fd;
            fdTracking[i].open = true;
            return;
        }
    }

    LOGD("fd tracker full, continuing without tracking fd=%d", fd);
}

static bool untrackFd(int fd) {
    for (int i = 0; i < MAX_TRACKED_FDS; i++) {
        if (fdTracking[i].open && fdTracking[i].fd == fd) {
            fdTracking[i].open = false;
            fdTracking[i].fd = -1;
            return true;
        }
    }
    return false;
}

static void closeTrackedFd(int fd) {
    if (fd < 0) {
        return;
    }

    bool wasTracked = untrackFd(fd);
    if (close(fd) == 0) {
        LOGD("closed fd=%d tracked=%s", fd, wasTracked ? "true" : "false");
    } else if (errno != EBADF) {
        LOGD("failed to close fd=%d tracked=%s errno=%d (%s)", fd, wasTracked ? "true" : "false", errno, strerror(errno));
    }
}

static int waitForEpollEvents(int epollFd, struct epoll_event *events, int maxEvents) {
    while (true) {
        int numFds = epoll_wait(epollFd, events, maxEvents, -1);
        if (numFds >= 0) {
            return numFds;
        }
        if (errno == EINTR) {
            continue;
        }
        LOGD("epoll_wait failed for epollFd=%d errno=%d (%s)", epollFd, errno, strerror(errno));
        return -1;
    }
}

static int waitForPollEvents(struct pollfd *pfds, nfds_t count) {
    while (true) {
        int res = poll(pfds, count, -1);
        if (res >= 0) {
            return res;
        }
        if (errno == EINTR) {
            continue;
        }
        LOGD("poll failed errno=%d (%s)", errno, strerror(errno));
        return -1;
    }
}

/*
 * Callback IDs resolved once instead of on every wakeup. Every connector object is a
 * com.winlator.xconnector.XConnectorEpoll (the callbacks are its private methods, so a
 * subclass would resolve to the same IDs), and that class stays loaded for the app's life.
 * Two threads racing here store identical values.
 */
static jmethodID gHandleNewConnection = NULL;
static jmethodID gHandleExistingConnection = NULL;

static bool resolveCallbacks(JNIEnv *env, jobject connector) {
    if (__atomic_load_n(&gHandleExistingConnection, __ATOMIC_ACQUIRE) != NULL) {
        return true;
    }
    jclass connectorClass = (*env)->GetObjectClass(env, connector);
    jmethodID newConn = (*env)->GetMethodID(env, connectorClass, "handleNewConnection", "(I)V");
    jmethodID existingConn = (*env)->GetMethodID(env, connectorClass, "handleExistingConnection", "(I)V");
    (*env)->DeleteLocalRef(env, connectorClass);
    if (newConn == NULL || existingConn == NULL) {
        LOGD("failed to resolve XConnectorEpoll callbacks");
        return false;
    }
    __atomic_store_n(&gHandleNewConnection, newConn, __ATOMIC_RELEASE);
    __atomic_store_n(&gHandleExistingConnection, existingConn, __ATOMIC_RELEASE);
    return true;
}

JNIEXPORT jint JNICALL
Java_com_winlator_xconnector_XConnectorEpollNative_createAFUnixSocket(JNIEnv *env, jclass clazz, jstring path) {
    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) {
        LOGD("socket creation failed errno=%d (%s)", errno, strerror(errno));
        return -1;
    }
    trackFd(fd);

    struct sockaddr_un serverAddr;
    memset(&serverAddr, 0, sizeof(serverAddr));
    serverAddr.sun_family = AF_LOCAL;

    const char *pathPtr = (*env)->GetStringUTFChars(env, path, 0);
    int addrLength = (int)(sizeof(sa_family_t) + strlen(pathPtr));
    strncpy(serverAddr.sun_path, pathPtr, sizeof(serverAddr.sun_path) - 1);
    serverAddr.sun_path[sizeof(serverAddr.sun_path) - 1] = '\0';
    (*env)->ReleaseStringUTFChars(env, path, pathPtr);

    unlink(serverAddr.sun_path);
    if (bind(fd, (struct sockaddr *) &serverAddr, addrLength) < 0) {
        LOGD("bind failed for fd=%d errno=%d (%s)", fd, errno, strerror(errno));
        closeTrackedFd(fd);
        return -1;
    }
    if (listen(fd, MAX_EVENTS) < 0) {
        LOGD("listen failed for fd=%d errno=%d (%s)", fd, errno, strerror(errno));
        closeTrackedFd(fd);
        return -1;
    }

    return fd;
}

JNIEXPORT jint JNICALL
Java_com_winlator_xconnector_XConnectorEpollNative_createEpollFd(JNIEnv *env, jclass clazz) {
    int fd = epoll_create(MAX_EVENTS);
    if (fd < 0) {
        LOGD("epoll_create failed errno=%d (%s)", errno, strerror(errno));
        return -1;
    }
    trackFd(fd);
    return fd;
}

JNIEXPORT jboolean JNICALL
Java_com_winlator_xconnector_XConnectorEpollNative_addFdToEpoll(JNIEnv *env, jclass clazz, jint epollFd, jint fd) {
    struct epoll_event event;
    event.data.fd = fd;
    event.events = EPOLLIN;
    if (epoll_ctl(epollFd, EPOLL_CTL_ADD, fd, &event) < 0) {
        LOGD("epoll_ctl ADD failed epollFd=%d fd=%d errno=%d (%s)", epollFd, fd, errno, strerror(errno));
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_winlator_xconnector_XConnectorEpollNative_removeFdFromEpoll(JNIEnv *env, jclass clazz, jint epollFd, jint fd) {
    if (epoll_ctl(epollFd, EPOLL_CTL_DEL, fd, NULL) < 0 && errno != EBADF && errno != ENOENT) {
        LOGD("epoll_ctl DEL failed epollFd=%d fd=%d errno=%d (%s)", epollFd, fd, errno, strerror(errno));
    }
}

JNIEXPORT jint JNICALL
Java_com_winlator_xconnector_XConnectorEpollNative_createEventFd(JNIEnv *env, jclass clazz) {
    int fd = eventfd(0, EFD_NONBLOCK);
    if (fd < 0) {
        LOGD("eventfd creation failed errno=%d (%s)", errno, strerror(errno));
        return -1;
    }
    trackFd(fd);
    return fd;
}

JNIEXPORT void JNICALL
Java_com_winlator_xconnector_XConnectorEpollNative_closeFd(JNIEnv *env, jclass clazz, jint fd) {
    closeTrackedFd(fd);
}

JNIEXPORT jboolean JNICALL
Java_com_winlator_xconnector_XConnectorEpollNative_doEpollIndefinitely(JNIEnv *env, jclass clazz, jobject connector, jint epollFd, jint serverFd, jboolean addClientToEpoll) {
    if (!resolveCallbacks(env, connector)) {
        return JNI_FALSE;
    }
    jmethodID handleNewConnection = __atomic_load_n(&gHandleNewConnection, __ATOMIC_ACQUIRE);
    jmethodID handleExistingConnection = __atomic_load_n(&gHandleExistingConnection, __ATOMIC_ACQUIRE);

    struct epoll_event events[MAX_EVENTS];
    int numFds = waitForEpollEvents(epollFd, events, MAX_EVENTS);
    if (numFds < 0) {
        return JNI_FALSE;
    }

    for (int i = 0; i < numFds; i++) {
        if (events[i].data.fd == serverFd) {
            int clientFd;
            do {
                clientFd = accept(serverFd, NULL, NULL);
            } while (clientFd < 0 && errno == EINTR);

            if (clientFd < 0) {
                if (errno != EAGAIN && errno != EWOULDBLOCK) {
                    LOGD("accept failed for serverFd=%d errno=%d (%s)", serverFd, errno, strerror(errno));
                }
                continue;
            }

            trackFd(clientFd);
            if (addClientToEpoll) {
                struct epoll_event event;
                event.data.fd = clientFd;
                event.events = EPOLLIN;
                if (epoll_ctl(epollFd, EPOLL_CTL_ADD, clientFd, &event) < 0) {
                    LOGD("epoll_ctl ADD failed for clientFd=%d errno=%d (%s)", clientFd, errno, strerror(errno));
                    closeTrackedFd(clientFd);
                    continue;
                }
            }
            (*env)->CallVoidMethod(env, connector, handleNewConnection, clientFd);
        } else if ((events[i].events & EPOLLIN) != 0) {
            (*env)->CallVoidMethod(env, connector, handleExistingConnection, events[i].data.fd);
        }
    }

    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_winlator_xconnector_XConnectorEpollNative_waitForSocketRead(JNIEnv *env, jclass clazz, jobject connector, jint clientFd, jint shutdownFd) {
    struct pollfd pfds[2];
    pfds[0].fd = clientFd;
    pfds[0].events = POLLIN;
    pfds[0].revents = 0;

    pfds[1].fd = shutdownFd;
    pfds[1].events = POLLIN;
    pfds[1].revents = 0;

    int res = waitForPollEvents(pfds, 2);
    if (res < 0 || (pfds[1].revents & POLLIN)) {
        return JNI_FALSE;
    }
    if (pfds[0].revents & POLLNVAL) {
        return JNI_FALSE;
    }

    /* Read pending data before honouring a hang-up, so a client's last request (e.g. CLOSE)
     * written just before it closed the socket is still handled. With POLLHUP set the next
     * poll returns at once; the read that then gets 0 bytes drops the client. */
    if (pfds[0].revents & POLLIN) {
        if (!resolveCallbacks(env, connector)) {
            return JNI_FALSE;
        }
        (*env)->CallVoidMethod(env, connector,
                               __atomic_load_n(&gHandleExistingConnection, __ATOMIC_ACQUIRE), clientFd);
        if ((*env)->ExceptionCheck(env)) {
            return JNI_FALSE;
        }
        return JNI_TRUE;
    }

    if (pfds[0].revents & (POLLERR | POLLHUP)) {
        return JNI_FALSE;
    }

    return JNI_TRUE;
}
