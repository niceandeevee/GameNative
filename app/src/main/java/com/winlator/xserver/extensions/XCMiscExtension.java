package com.winlator.xserver.extensions;

import static com.winlator.xserver.XClientRequestHandler.RESPONSE_CODE_SUCCESS;

import com.winlator.xconnector.XInputStream;
import com.winlator.xconnector.XOutputStream;
import com.winlator.xconnector.XStreamLock;
import com.winlator.xserver.XClient;
import com.winlator.xserver.errors.BadImplementation;
import com.winlator.xserver.errors.XRequestError;

import java.io.IOException;

import timber.log.Timber;

/**
 * Hands out resource ids again that a client no longer uses. A client counts through its 4 million ids once and then
 * asks here for more; Wine takes about five per frame it draws through a window's device context, and without an
 * answer Xlib gives up and the program stops drawing for good (Battle.net after 15 minutes at 900 frames a second).
 */
public class XCMiscExtension implements Extension {
    public static final byte MAJOR_OPCODE = -107;

    private static abstract class ClientOpcodes {
        private static final byte GET_VERSION = 0;
        private static final byte GET_XID_RANGE = 1;
        private static final byte GET_XID_LIST = 2;
    }

    @Override
    public String getName() {
        return "XC-MISC";
    }

    @Override
    public byte getMajorOpcode() {
        return MAJOR_OPCODE;
    }

    @Override
    public byte getFirstErrorId() { return 0; }

    @Override
    public byte getFirstEventId() { return 0; }

    private static void getVersion(XClient client, XInputStream inputStream, XOutputStream outputStream) throws IOException {
        inputStream.skip(4);
        try (XStreamLock lock = outputStream.lock()) {
            writeReplyHeader(client, outputStream, 0);
            outputStream.writeShort((short)1);
            outputStream.writeShort((short)1);
            outputStream.writePad(20);
        }
    }

    private static void getXIDRange(XClient client, XOutputStream outputStream) throws IOException {
        int[] range = client.xServer.findFreeResourceIds(client.resourceIDBase);
        Timber.i("Client %x used up its resource ids: next %d from %x", client.resourceIDBase, range[1], range[0]);
        try (XStreamLock lock = outputStream.lock()) {
            writeReplyHeader(client, outputStream, 0);
            // start 0 with count 1 is the protocol's "none left"
            outputStream.writeInt(range[1] > 0 ? range[0] : 0);
            outputStream.writeInt(Math.max(range[1], 1));
            outputStream.writePad(16);
        }
    }

    private static void getXIDList(XClient client, XInputStream inputStream, XOutputStream outputStream) throws IOException {
        int wanted = inputStream.readInt();
        int[] range = client.xServer.findFreeResourceIds(client.resourceIDBase);
        int count = Math.max(0, Math.min(Math.min(wanted, range[1]), MAX_LIST));
        try (XStreamLock lock = outputStream.lock()) {
            writeReplyHeader(client, outputStream, count);
            outputStream.writeInt(count);
            outputStream.writePad(20);
            for (int i = 0; i < count; i++) outputStream.writeInt(range[0] + i);
        }
    }

    /** The reply may be shorter than what was asked for. */
    private static final int MAX_LIST = 1024;

    private static void writeReplyHeader(XClient client, XOutputStream outputStream, int length) throws IOException {
        outputStream.writeByte(RESPONSE_CODE_SUCCESS);
        outputStream.writeByte((byte)0);
        outputStream.writeShort(client.getSequenceNumber());
        outputStream.writeInt(length);
    }

    @Override
    public void handleRequest(XClient client, XInputStream inputStream, XOutputStream outputStream) throws IOException, XRequestError {
        switch (client.getRequestData()) {
            case ClientOpcodes.GET_VERSION:
                getVersion(client, inputStream, outputStream);
                break;
            case ClientOpcodes.GET_XID_RANGE:
                getXIDRange(client, outputStream);
                break;
            case ClientOpcodes.GET_XID_LIST:
                getXIDList(client, inputStream, outputStream);
                break;
            default:
                throw new BadImplementation();
        }
    }
}
