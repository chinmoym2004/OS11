package com.aaditech.os11.packetlab;

import android.os.ParcelFileDescriptor;

interface ILab {
    void load(String stack);
    /** Forwards a real tunnel for the two test networks, which lead to loopback. */
    boolean startTestNetworks(int udpIdleSeconds);
    /** Forwards everything this device sends. */
    boolean startAllTraffic();
    /** Forwards packets written to the other end of a socket pair. */
    boolean startPackets(in ParcelFileDescriptor packets, boolean testNetworks);
    void stop();
    /** In the order of the enum in fwd.h. */
    long[] stats();
    /** Proportional and private dirty memory in KiB, CPU time in ms, open descriptors. */
    long[] usage();
    oneway void exit();
}
