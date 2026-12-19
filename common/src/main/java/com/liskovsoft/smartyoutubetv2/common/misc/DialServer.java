package com.liskovsoft.smartyoutubetv2.common.misc;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Build;

import com.liskovsoft.mediaserviceinterfaces.RemoteControlService;
import com.liskovsoft.sharedutils.mylogger.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URLDecoder;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Minimal DIAL server (http://www.dial-multiscreen.org) that makes the app show up in the cast dialog of
 * YouTube senders on the same network, the way smart TVs do.
 *
 * <p>The sender finds us with an SSDP M-SEARCH for {@link #DIAL_ST}, reads the device description
 * (which carries the {@code Application-URL} header) and the state of the "YouTube" app, and launches it with
 * {@code POST /apps/YouTube} and a body of {@code pairingCode=...&theme=cl&dialLaunch=watch|browse}.
 * We register that pairing code for our lounge screen, after which the sender controls us through the lounge
 * session the app already listens to for "Link with TV code".
 */
public class DialServer {
    private static final String TAG = DialServer.class.getSimpleName();
    private static final String SSDP_ADDRESS = "239.255.255.250";
    private static final int SSDP_PORT = 1900;
    private static final String DIAL_ST = "urn:dial-multiscreen-org:service:dial:1";
    private static final String APP_NAME = "YouTube";
    private static final int HTTP_PORT = 8090;
    private static final int MAX_BODY_SIZE = 16 * 1024;
    /**
     * Of a request's line and of each of its headers, and how many headers: a sender's are a few short ones. What goes past them isn't
     * read on (see readLine): a peer that sent one line without end took the app's memory, and the app with it.
     */
    private static final int MAX_LINE_LENGTH = 8 * 1024;
    private static final int MAX_HEADERS = 100;
    /**
     * Requests handled at once, each on a thread of its own: more are closed unanswered, so a peer can't open them without end
     */
    private static final int MAX_CLIENTS = 8;
    /**
     * Who the device says made it, to a sender that reads its description
     */
    private static final String MANUFACTURER = "Electric Eel";
    private static DialServer sInstance;
    /** for the download dialog (Oma & Opa): what the server did, to see why a phone may not list the TV */
    public static volatile int sSearches;
    public static volatile int sDescriptions;
    public static volatile int sLaunches;
    public static volatile int sAppStatusAsks;
    public static volatile int sNotFound;
    @androidx.annotation.Nullable
    public static volatile String sLastPath;
    @androidx.annotation.Nullable
    public static volatile String sProblem;

    public static boolean isRunning() {
        return sInstance != null && sInstance.mRunning;
    }

    @androidx.annotation.Nullable
    public static String name() {
        return sInstance != null ? sInstance.mFriendlyName : null;
    }

    private final Context mContext;
    private final String mUdn;
    private final String mFriendlyName;
    private final RemoteControlService mRemoteControlService;
    private final Runnable mOnLaunch;
    private WifiManager.MulticastLock mMulticastLock;
    private MulticastSocket mSsdpSocket;
    private ServerSocket mHttpSocket;
    private volatile boolean mRunning;
    private volatile boolean mAppRunning;
    private final AtomicInteger mClients = new AtomicInteger();

    public interface Factory {
        DialServer create();
    }

    public DialServer(Context context, String udn, String friendlyName, RemoteControlService remoteControlService, Runnable onLaunch) {
        mContext = context.getApplicationContext();
        mUdn = udn;
        mFriendlyName = friendlyName;
        mRemoteControlService = remoteControlService;
        mOnLaunch = onLaunch;
    }

    public static synchronized void startStop(boolean enable, Factory factory) {
        if (enable && sInstance == null) {
            sInstance = factory.create();
            sInstance.start();
        } else if (!enable && sInstance != null) {
            sInstance.stop();
            sInstance = null;
        }
    }

    private void start() {
        mRunning = true;

        WifiManager wifiManager = (WifiManager) mContext.getSystemService(Context.WIFI_SERVICE);
        if (wifiManager != null) {
            mMulticastLock = wifiManager.createMulticastLock(TAG);
            mMulticastLock.setReferenceCounted(false);
            mMulticastLock.acquire();
        }

        Thread httpThread = new Thread(this::runHttp, "DialHttp");
        httpThread.setDaemon(true);
        httpThread.start();

        Thread ssdpThread = new Thread(this::runSsdp, "DialSsdp");
        ssdpThread.setDaemon(true);
        ssdpThread.start();
    }

    private void stop() {
        mRunning = false;
        closeQuietly(mSsdpSocket);
        closeQuietly(mHttpSocket);
        if (mMulticastLock != null && mMulticastLock.isHeld()) {
            mMulticastLock.release();
        }
    }

    // SSDP

    private void runSsdp() {
        try {
            mSsdpSocket = new MulticastSocket(null);
            mSsdpSocket.setReuseAddress(true);
            mSsdpSocket.bind(new InetSocketAddress(SSDP_PORT));
            // On each network of the device (Wi-Fi and cable), not only the default one: there the phone's searches may not arrive
            InetSocketAddress group = new InetSocketAddress(InetAddress.getByName(SSDP_ADDRESS), SSDP_PORT);
            boolean joined = false;
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                try {
                    if (ni.isUp() && !ni.isLoopback() && ni.supportsMulticast() && hasIpv4(ni)) {
                        mSsdpSocket.joinGroup(group, ni);
                        joined = true;
                    }
                } catch (IOException e) {
                    Log.w(TAG, "SSDP join %s: %s", ni.getName(), e.getMessage());
                }
            }
            if (!joined) {
                mSsdpSocket.joinGroup(InetAddress.getByName(SSDP_ADDRESS));
            }
            Log.d(TAG, "SSDP listening");
            sProblem = null;
            Thread notify = new Thread(this::runNotify, "DialNotify");
            notify.setDaemon(true);
            notify.start();
            Thread selfTest = new Thread(this::runSelfTest, "DialSelfTest");
            selfTest.setDaemon(true);
            selfTest.start();

            byte[] buffer = new byte[2048];
            while (mRunning) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                mSsdpSocket.receive(packet);
                String request = new String(packet.getData(), 0, packet.getLength(), "UTF-8");
                if (!request.startsWith("M-SEARCH")) {
                    continue;
                }
                if (request.contains(SELF_TEST_HEADER)) {
                    sSelfHeard = true;              // our own search came in over the network: the listening works
                }
                String st = getHeader(request, "ST");
                if (st == null) {
                    continue;
                }
                if (DIAL_ST.equals(st) || "ssdp:all".equals(st)) {
                    sSearches++;
                    answerSearch(packet.getAddress(), packet.getPort(), DIAL_ST);
                } else if ("urn:dial-multiscreen-org:device:dial:1".equals(st) || "upnp:rootdevice".equals(st)) {
                    sSearches++;
                    answerSearch(packet.getAddress(), packet.getPort(), st);
                }
            }
        } catch (IOException e) {
            if (mRunning) {
                Log.e(TAG, "SSDP error: %s", e.getMessage());
                sProblem = "Suche im Netz: " + e.getMessage();
            }
        } finally {
            closeQuietly(mSsdpSocket);
        }
    }

    private static final String SELF_TEST_HEADER = "X-ELECTRICEEL-SELFTEST";
    /** the self test (see runSelfTest): our own search heard by the listener; answered by us; other DIAL devices that answered */
    public static volatile boolean sSelfHeard;
    public static volatile boolean sSelfAnswered;
    public static volatile int sOthers = -1;
    public static volatile String sSelfTestNote;

    /**
     * As a phone would: a search for DIAL devices sent into each network of the device (the multicast group), from a socket of its own,
     * the answers taken for 3 s. Heard by our own listener (port 1900) and answered: what a phone needs from us works on that network;
     * then a phone that still doesn't list the TV doesn't get its search to it (the router). At the start and every 2 min.
     */
    private void runSelfTest() {
        try {
            Thread.sleep(3_000);
            while (mRunning) {
                sSelfHeard = false;
                boolean answered = false;
                java.util.Set<String> others = new java.util.HashSet<>();
                java.util.Set<String> mine = new java.util.HashSet<>();
                StringBuilder note = new StringBuilder();
                for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    String ip = ipv4(ni);
                    if (ip == null || !ni.isUp() || ni.isLoopback() || !ni.supportsMulticast()) continue;
                    mine.add(ip);
                    String msg = "M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: " + SSDP_ADDRESS + ":" + SSDP_PORT + "\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 1\r\n" +
                            "ST: " + DIAL_ST + "\r\n" +
                            SELF_TEST_HEADER + ": 1\r\n" +
                            "\r\n";
                    byte[] data = msg.getBytes("UTF-8");
                    try (MulticastSocket socket = new MulticastSocket(0)) {
                        socket.setNetworkInterface(ni);
                        socket.setTimeToLive(2);
                        socket.setLoopbackMode(false);      // false = loopback on (the API's double negative)
                        socket.setSoTimeout(500);
                        socket.send(new DatagramPacket(data, data.length, InetAddress.getByName(SSDP_ADDRESS), SSDP_PORT));
                        long end = System.currentTimeMillis() + 3_000;
                        byte[] buf = new byte[2048];
                        while (System.currentTimeMillis() < end) {
                            DatagramPacket in = new DatagramPacket(buf, buf.length);
                            try {
                                socket.receive(in);
                            } catch (java.net.SocketTimeoutException e) {
                                continue;
                            }
                            String answer = new String(in.getData(), 0, in.getLength(), "UTF-8");
                            String from = in.getAddress().getHostAddress();
                            if (answer.contains(mUdn)) {
                                answered = true;
                            } else {
                                others.add(from);
                            }
                        }
                    } catch (IOException e) {
                        note.append(ni.getName()).append(": ").append(e.getMessage()).append("; ");
                    }
                }
                others.removeAll(mine);
                sSelfAnswered = answered;
                sOthers = others.size();
                sSelfTestNote = note.length() > 0 ? note.toString() : null;
                Log.i(TAG, "self test: heard %s, answered %s, others %s %s", sSelfHeard, answered, others, note);
                Thread.sleep(120_000);
            }
        } catch (InterruptedException | IOException | RuntimeException ignored) {
        }
    }

    /** "here I am" into the network now and then (and at the start): phones that only listen find the TV too */
    private void runNotify() {
        try {
            Thread.sleep(1_000);
            while (mRunning) {
                for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    String ip = ipv4(ni);
                    if (ip == null || !ni.isUp() || ni.isLoopback() || !ni.supportsMulticast()) {
                        continue;
                    }
                    for (String nt : new String[] {"upnp:rootdevice", "urn:dial-multiscreen-org:device:dial:1", DIAL_ST}) {
                        String msg = "NOTIFY * HTTP/1.1\r\n" +
                                "HOST: " + SSDP_ADDRESS + ":" + SSDP_PORT + "\r\n" +
                                "CACHE-CONTROL: max-age=1800\r\n" +
                                "LOCATION: http://" + ip + ":" + HTTP_PORT + "/dd.xml\r\n" +
                                "NT: " + nt + "\r\n" +
                                "NTS: ssdp:alive\r\n" +
                                "SERVER: Linux/" + Build.VERSION.RELEASE + " UPnP/1.0 ElectricEel/1.0\r\n" +
                                "USN: uuid:" + mUdn + "::" + nt + "\r\n" +
                                "BOOTID.UPNP.ORG: 1\r\n" +
                                "\r\n";
                        byte[] data = msg.getBytes("UTF-8");
                        try (MulticastSocket socket = new MulticastSocket()) {
                            socket.setNetworkInterface(ni);
                            socket.setTimeToLive(4);
                            socket.send(new DatagramPacket(data, data.length, InetAddress.getByName(SSDP_ADDRESS), SSDP_PORT));
                        } catch (IOException e) {
                            Log.d(TAG, "NOTIFY %s: %s", ni.getName(), e.getMessage());
                        }
                    }
                }
                Thread.sleep(30_000);
            }
        } catch (InterruptedException | IOException | RuntimeException ignored) {
        }
    }

    /** the device's addresses on its networks, e.g. "wlan0 192.168.178.23" (to compare with the phone's) */
    public static String addresses() {
        StringBuilder sb = new StringBuilder();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                String ip = ipv4(ni);
                if (ip == null || !ni.isUp() || ni.isLoopback()) continue;
                if (sb.length() > 0) sb.append(", ");
                sb.append(ni.getName()).append(' ').append(ip);
            }
        } catch (Exception ignored) {
        }
        return sb.length() > 0 ? sb.toString() : "keine";
    }

    private static boolean hasIpv4(NetworkInterface ni) {
        return ipv4(ni) != null;
    }

    @androidx.annotation.Nullable
    private static String ipv4(NetworkInterface ni) {
        for (InetAddress address : Collections.list(ni.getInetAddresses())) {
            if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                return address.getHostAddress();
            }
        }
        return null;
    }

    /** our address on the network the phone is on (its first three numbers alike), else the first one */
    @androidx.annotation.Nullable
    private static String localIpFor(InetAddress peer) {
        try {
            byte[] p = peer.getAddress();
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (java.net.InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress a = ia.getAddress();
                    if (!(a instanceof Inet4Address) || p.length != 4) continue;
                    int prefix = ia.getNetworkPrefixLength();
                    int mine = java.nio.ByteBuffer.wrap(a.getAddress()).getInt();
                    int theirs = java.nio.ByteBuffer.wrap(p).getInt();
                    int mask = prefix <= 0 ? 0 : prefix >= 32 ? -1 : -1 << (32 - prefix);
                    if ((mine & mask) == (theirs & mask)) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return getLocalIp();
    }

    private void answerSearch(InetAddress address, int port, String st) throws UnsupportedEncodingException {
        String ip = localIpFor(address);
        if (ip == null) {
            sProblem = "Keine eigene Netzwerkadresse gefunden";
            return;
        }
        String response = "HTTP/1.1 200 OK\r\n" +
                "CACHE-CONTROL: max-age=1800\r\n" +
                "DATE: " + new java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).format(new java.util.Date()) + "\r\n" +
                "EXT:\r\n" +
                "LOCATION: http://" + ip + ":" + HTTP_PORT + "/dd.xml\r\n" +
                "SERVER: Linux/" + Build.VERSION.RELEASE + " UPnP/1.0 ElectricEel/1.0\r\n" +
                "ST: " + st + "\r\n" +
                "USN: uuid:" + mUdn + "::" + st + "\r\n" +
                "BOOTID.UPNP.ORG: 1\r\n" +
                "CONFIGID.UPNP.ORG: 1\r\n" +
                "\r\n";
        byte[] data = response.getBytes("UTF-8");
        try {
            // from port 1900 itself, as TVs answer (a reply from another port is dropped by some phones); else from a port of its own
            MulticastSocket own = mSsdpSocket;
            if (own != null && !own.isClosed()) {
                own.send(new DatagramPacket(data, data.length, address, port));
            } else {
                try (DatagramSocket socket = new DatagramSocket()) {
                    socket.send(new DatagramPacket(data, data.length, address, port));
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "SSDP reply failed: %s", e.getMessage());
            sProblem = "Antwort ans Handy: " + e.getMessage();
        }
    }

    // HTTP

    private void runHttp() {
        try {
            mHttpSocket = new ServerSocket();
            mHttpSocket.setReuseAddress(true);
            mHttpSocket.bind(new InetSocketAddress(HTTP_PORT));
            Log.d(TAG, "HTTP listening on %s", HTTP_PORT);
            while (mRunning) {
                Socket client = mHttpSocket.accept();

                if (mClients.incrementAndGet() > MAX_CLIENTS) {
                    mClients.decrementAndGet();
                    closeQuietly(client);
                    continue;
                }

                Thread thread = new Thread(() -> handle(client), "DialClient");
                thread.setDaemon(true);
                thread.start();
            }
        } catch (IOException e) {
            if (mRunning) {
                Log.e(TAG, "HTTP error: %s", e.getMessage());
                sProblem = "Port " + HTTP_PORT + ": " + e.getMessage();
            }
        } finally {
            // Stopped before it was bound, the stop had nothing to close: the port would stay taken, and the next start couldn't bind it
            closeQuietly(mHttpSocket);
        }
    }

    private void handle(Socket client) {
        try (Socket socket = client) {
            socket.setSoTimeout(10_000);
            InputStream in = socket.getInputStream();
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            String requestLine = readLine(reader);
            if (requestLine == null) {
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                return;
            }
            String method = parts[0];
            // "/apps//YouTube" (an Application-URL with its slash, and the sender's own) is "/apps/YouTube"; no query
            String path = parts[1].replaceAll("/{2,}", "/");
            int q = path.indexOf('?');
            if (q >= 0) path = path.substring(0, q);
            sLastPath = method + " " + parts[1];
            int contentLength = 0;
            int headers = 0;
            String line;
            while ((line = readLine(reader)) != null && !line.isEmpty()) {
                if (++headers > MAX_HEADERS) {
                    return;
                }

                int colon = line.indexOf(':');
                if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase("Content-Length")) {
                    try {
                        contentLength = Integer.parseInt(line.substring(colon + 1).trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            String body = "";
            if (contentLength > 0 && contentLength <= MAX_BODY_SIZE) {
                char[] chars = new char[contentLength];
                int read = 0;
                while (read < contentLength) {
                    int count = reader.read(chars, read, contentLength - read);
                    if (count < 0) {
                        break;
                    }
                    read += count;
                }
                body = new String(chars, 0, read);
            }

            OutputStream out = socket.getOutputStream();
            String ip = socket.getLocalAddress() instanceof Inet4Address ? socket.getLocalAddress().getHostAddress() : getLocalIp();
            String base = "http://" + ip + ":" + HTTP_PORT;
            String appPath = "/apps/" + APP_NAME;

            Map<String, String> cors = new HashMap<>();
            cors.put("Access-Control-Allow-Origin", "*");
            if ("GET".equals(method) && path.startsWith("/dd.xml")) {
                sDescriptions++;
                Map<String, String> h = new HashMap<>(cors);
                // without a slash at the end, as servers the YouTube app lists (peer-dial): it adds "/YouTube" itself
                h.put("Application-URL", base + "/apps");
                respond(out, "200 OK", "application/xml", deviceDescription(base), h);
            } else if ("OPTIONS".equals(method)) {
                Map<String, String> h = new HashMap<>(cors);
                h.put("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS");
                h.put("Access-Control-Allow-Headers", "Content-Type, Origin");
                respond(out, "204 No Content", null, null, h);
            } else if ("GET".equals(method) && stripSlash(path).equals("/apps")) {
                respond(out, "204 No Content", null, null, cors);
            } else if ("GET".equals(method) && stripSlash(path).equals(appPath)) {
                sAppStatusAsks++;
                respond(out, "200 OK", "application/xml", appStatus(base + appPath), cors);
            } else if ("POST".equals(method) && stripSlash(path).equals(appPath)) {
                String pairingCode = parseForm(body).get("pairingCode");
                sLaunches++;
                mAppRunning = true;
                respond(out, "201 Created", null, null, Collections.singletonMap("Location", base + appPath + "/run"));
                // The sender has the whole of its answer, as it had when the pairing ran apart from the request
                socket.shutdownOutput();
                onLaunch(pairingCode);
            } else if ("DELETE".equals(method) && path.startsWith(appPath)) {
                mAppRunning = false;
                respond(out, "200 OK", null, null, cors);
            } else {
                sNotFound++;
                respond(out, "404 Not Found", null, null, null);
            }
        } catch (IOException | RuntimeException e) {
            // Whatever a peer sent: uncaught on this thread, it would end the app
            Log.d(TAG, "HTTP client error: %s", e.getMessage());
        } finally {
            mClients.decrementAndGet();
        }
    }

    /**
     * A line of the request, without its end; null when there's no more. BufferedReader#readLine keeps a line of any length.
     */
    private static String readLine(BufferedReader reader) throws IOException {
        StringBuilder line = new StringBuilder();
        int c;

        while ((c = reader.read()) != -1 && c != '\n') {
            if (line.length() >= MAX_LINE_LENGTH) {
                throw new IOException("A line of more than " + MAX_LINE_LENGTH + " characters");
            }

            if (c != '\r') {
                line.append((char) c);
            }
        }

        return c == -1 && line.length() == 0 ? null : line.toString();
    }

    private void onLaunch(String pairingCode) {
        Log.d(TAG, "Launch requested, pairing code present: %s", pairingCode != null);
        if (pairingCode == null) {
            return;
        }

        // On the request's own thread, answered already: a thread per launch had no limit (see MAX_CLIENTS)
        try {
            boolean ok = mRemoteControlService.registerPairingCode(pairingCode);
            if (!ok) {
                sProblem = "YouTube hat die Verbindung vom Handy nicht angenommen";
            }
            if (ok && mOnLaunch != null) {
                mOnLaunch.run();
            }
        } catch (RuntimeException e) {
            // YouTube can't be reached (e.g. its name isn't resolved): the request throws (see RetrofitHelper#getResponse). Uncaught
            // on a thread of its own, that ended the app.
            Log.e(TAG, "Can't register the pairing code: %s", e.getMessage());
        }
    }

    /** with the DIAL service in its serviceList: without it the YouTube app doesn't list the device */
    private String deviceDescription(String base) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
                "<root xmlns=\"urn:schemas-upnp-org:device-1-0\" xmlns:r=\"urn:restful-tv-org:schemas:upnp-dd\">\n" +
                "  <specVersion><major>1</major><minor>0</minor></specVersion>\n" +
                "  <URLBase>" + base + "</URLBase>\n" +
                "  <device>\n" +
                "    <deviceType>urn:dial-multiscreen-org:device:dial:1</deviceType>\n" +
                "    <friendlyName>" + escapeXml(mFriendlyName) + "</friendlyName>\n" +
                "    <manufacturer>" + MANUFACTURER + "</manufacturer>\n" +
                "    <modelName>" + escapeXml(Build.MODEL) + "</modelName>\n" +
                "    <UDN>uuid:" + mUdn + "</UDN>\n" +
                "    <serviceList>\n" +
                "      <service>\n" +
                "        <serviceType>urn:dial-multiscreen-org:service:dial:1</serviceType>\n" +
                "        <serviceId>urn:dial-multiscreen-org:serviceId:dial</serviceId>\n" +
                "        <controlURL>/ssdp/notfound</controlURL>\n" +
                "        <eventSubURL>/ssdp/notfound</eventSubURL>\n" +
                "        <SCPDURL>/ssdp/notfound</SCPDURL>\n" +
                "      </service>\n" +
                "    </serviceList>\n" +
                "  </device>\n" +
                "</root>";
    }

    /** no additionalData: the phone then sends a pairing code with the launch, which is registered for our screen (see onLaunch) */
    private String appStatus(String appUrl) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
                "<service xmlns=\"urn:dial-multiscreen-org:schemas:dial\" dialVer=\"1.7\">\n" +
                "  <name>" + APP_NAME + "</name>\n" +
                "  <options allowStop=\"true\"/>\n" +
                "  <state>" + (mAppRunning ? "running" : "stopped") + "</state>\n" +
                "  <link rel=\"run\" href=\"run\"/>\n" +
                "</service>";
    }

    private static void respond(OutputStream out, String status, String contentType, String body, Map<String, String> headers)
            throws IOException {
        byte[] data = body != null ? body.getBytes("UTF-8") : new byte[0];
        StringBuilder head = new StringBuilder("HTTP/1.1 ").append(status).append("\r\n");
        if (headers != null) {
            for (Map.Entry<String, String> header : headers.entrySet()) {
                head.append(header.getKey()).append(": ").append(header.getValue()).append("\r\n");
            }
        }
        if (contentType != null) {
            head.append("Content-Type: ").append(contentType).append("\r\n");
        }
        head.append("Content-Length: ").append(data.length).append("\r\n");
        head.append("Connection: close\r\n\r\n");
        out.write(head.toString().getBytes("UTF-8"));
        out.write(data);
        out.flush();
    }

    // Helpers

    private static String getHeader(String message, String name) {
        for (String line : message.split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase(name)) {
                return line.substring(colon + 1).trim();
            }
        }
        return null;
    }

    private static Map<String, String> parseForm(String body) {
        Map<String, String> result = new HashMap<>();
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            try {
                result.put(URLDecoder.decode(pair.substring(0, eq), "UTF-8"), URLDecoder.decode(pair.substring(eq + 1), "UTF-8"));
            } catch (Exception ignored) {
            }
        }
        return result;
    }

    private static String stripSlash(String path) {
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        return path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }

    private static String escapeXml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String getLocalIp() {
        try {
            for (NetworkInterface networkInterface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!networkInterface.isUp() || networkInterface.isLoopback() || networkInterface.isVirtual()) {
                    continue;
                }
                String name = networkInterface.getName().toLowerCase(Locale.ROOT);
                if (!name.startsWith("wlan") && !name.startsWith("eth")) {
                    continue;
                }
                for (InetAddress address : Collections.list(networkInterface.getInetAddresses())) {
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (SocketException e) {
            Log.e(TAG, "Can't get local address: %s", e.getMessage());
        }
        return null;
    }

    private static void closeQuietly(DatagramSocket socket) {
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    private static void closeQuietly(ServerSocket socket) {
        if (socket != null && !socket.isClosed()) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}
