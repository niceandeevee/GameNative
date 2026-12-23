package app.gamenative.service;

import java.net.InetSocketAddress;

import in.dragonbra.javasteam.networking.steam3.ProtocolTypes;
import in.dragonbra.javasteam.steam.discovery.ServerRecord;

/** In Java because JavaSteam's only constructor that doesn't look the host up is internal to its Kotlin module. */
final class SteamServerRecords {
    private SteamServerRecords() {}

    static ServerRecord unresolved(String host, int port, ProtocolTypes type) {
        return new ServerRecord(InetSocketAddress.createUnresolved(host, port), type);
    }
}
