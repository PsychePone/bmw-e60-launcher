/*
 * Copyright (C) 2017 Genymobile
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Zmiany dla E60 (2026): pakiet, połączenie po Wi-Fi zamiast adb (szczegóły w komentarzach). Źródło: Genymobile/gnirehtet v2.5.1.
 */

package pl.grabiec.e60launcher.vpn;

import android.net.VpnService;
import android.util.Log;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

public final class RelayTunnel implements Tunnel {

    private static final String TAG = RelayTunnel.class.getSimpleName();

    /** E60: przekaźnik w aplikacji BMW Link na telefonie (adres telefonu w sieci Wi-Fi radia), zamiast adb reverse. */
    public static volatile String host = null;
    public static final int PORT = 31416;

    private final Socket localSocket = new Socket();

    private RelayTunnel() {
        // exposed through open() static method
    }

    @SuppressWarnings("unused")
    public static RelayTunnel open(VpnService vpnService) throws IOException {
        Log.d(TAG, "Opening a new relay tunnel...");
        // E60: gniazdo TCP do telefonu musi omijać własny VPN
        RelayTunnel t = new RelayTunnel();
        vpnService.protect(t.localSocket);
        return t;
    }

    public void connect() throws IOException {
        String h = host;
        if (h == null) throw new IOException("brak adresu telefonu");
        localSocket.connect(new InetSocketAddress(h, PORT), 3000);
        localSocket.setTcpNoDelay(true);
        readClientId(localSocket.getInputStream());
    }

    /**
     * The relay server is accessible through an "adb reverse" port redirection.
     * <p>
     * If the port redirection is enabled but the relay server is not started, then the call to
     * channel.connect() will succeed, but the first read() will return -1.
     * <p>
     * As a consequence, the connection state of the relay server would be invalid temporarily (we
     * would switch to CONNECTED state then switch back to DISCONNECTED).
     * <p>
     * To avoid this problem, we must actually read from the server, so that an error occurs
     * immediately if the relay server is not accessible.
     * <p>
     * Therefore, the relay server immediately sends the client id: consume it and log it.
     *
     * @param inputStream the input stream to receive data from the relay server
     * @throws IOException if an I/O error occurs
     */
    private static void readClientId(InputStream inputStream) throws IOException {
        Log.d(TAG, "Requesting client id");
        int clientId = new DataInputStream(inputStream).readInt();
        Log.d(TAG, "Connected to the relay server as #" + Binary.unsigned(clientId));
    }

    @Override
    public void send(byte[] packet, int len) throws IOException {
        if (false) {
            Log.v(TAG, "Sending packet: " + Binary.buildPacketString(packet, len));
        }
        localSocket.getOutputStream().write(packet, 0, len);
    }

    @Override
    public int receive(byte[] packet) throws IOException {
        int r = localSocket.getInputStream().read(packet);
        if (false) {
            Log.v(TAG, "Receiving packet: " + Binary.buildPacketString(packet, r));
        }
        return r;
    }

    @Override
    public void close() {
        try {
            if (localSocket.isConnected()) {
                // close the streams to interrupt pending read and writes
                try { localSocket.shutdownInput(); } catch (IOException ignored) { }
                try { localSocket.shutdownOutput(); } catch (IOException ignored) { }
            }
            localSocket.close();
        } catch (IOException e) {
            // what could we do?
            throw new RuntimeException(e);
        }
    }
}
