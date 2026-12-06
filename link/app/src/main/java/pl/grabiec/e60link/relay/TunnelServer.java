package pl.grabiec.e60link.relay;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.List;

/**
 * Handle the connections from the clients.
 */
public class TunnelServer {

    private static final String TAG = TunnelServer.class.getSimpleName();

    private final List<Client> clients = new ArrayList<>();

    /** E60: kto może korzystać z przekaźnika (radio z bieżącej sesji BMW Link). */
    public static volatile java.util.function.Predicate<java.net.InetAddress> allow = null;

    public TunnelServer(int port, Selector selector) throws IOException {
        ServerSocketChannel serverSocketChannel = ServerSocketChannel.open();
        serverSocketChannel.configureBlocking(false);
        // ServerSocketChannel.bind() requires API 24
        // E60: radio łączy się po Wi-Fi (nie adb reverse) – wszystkie adresy, wpuszczamy tylko radio ([allow])
        serverSocketChannel.socket().setReuseAddress(true);
        serverSocketChannel.socket().bind(new InetSocketAddress(port));

        SelectionHandler socketChannelHandler = (selectionKey) -> {
            try {
                ServerSocketChannel channel = (ServerSocketChannel) selectionKey.channel();
                acceptClient(selector, channel);
            } catch (IOException e) {
                Log.e(TAG, "Cannot accept client", e);
            }
        };
        serverSocketChannel.register(selector, SelectionKey.OP_ACCEPT, socketChannelHandler);
    }

    private void acceptClient(Selector selector, ServerSocketChannel serverSocketChannel) throws IOException {
        SocketChannel socketChannel = serverSocketChannel.accept();
        if (socketChannel == null) return;
        java.net.InetAddress from = socketChannel.socket().getInetAddress();
        if (allow == null || !allow.test(from)) {
            pl.grabiec.e60link.Diag.INSTANCE.log(TAG, "internet dla radia: odrzucono " + from + " (to nie radio z sesji)");
            socketChannel.close();
            return;
        }
        socketChannel.configureBlocking(false);
        // will register the socket on the selector
        Client client = new Client(selector, socketChannel, this::removeClient);
        clients.add(client);
        pl.grabiec.e60link.Diag.INSTANCE.log(TAG, "internet dla radia: radio podłączone do tunelu (" + from.getHostAddress() + ")");
    }

    private void removeClient(Client client) {
        clients.remove(client);
        pl.grabiec.e60link.Diag.INSTANCE.log(TAG, "internet dla radia: tunel zamknięty");
    }

    public void cleanUp() {
        for (Client client : clients) {
            client.cleanExpiredConnections();
        }
    }
}
