// The interface both forwarders implement, so that the app and its tests cannot tell them apart.
#pragma once

enum {
    FWD_RUNNING,
    FWD_TCP_OPEN,
    FWD_TCP_TOTAL,
    FWD_TCP_OVER_LIMIT,
    FWD_TCP_CONNECT_FAILED,
    FWD_UDP_OPEN,
    FWD_UDP_TOTAL,
    FWD_UDP_OVER_LIMIT,
    FWD_PROTECT_FAILED,
    FWD_PACKETS_IN,
    FWD_MALFORMED,
    FWD_BYTES_UP,
    FWD_BYTES_DOWN,
    FWD_PINGS_DROPPED,
    FWD_FORBIDDEN,
    FWD_STAT_COUNT
};

// Takes ownership of tun_fd and closes it when it stops. With redirect set, 192.0.2.0/24 and
// 2001:db8::/32 lead to this device's loopback, where the tests run their servers, and nothing else
// is reachable. Without it loopback is refused. Returns 0 or -1.
int fwd_start(int tun_fd, int mtu, int redirect, int udp_idle_seconds);
// Returns once every connection and the tunnel are closed.
void fwd_stop(void);
void fwd_stats(long long *out);
