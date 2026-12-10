package com.hzlock.coloros.core.permission;

import android.content.Context;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509TrustManager;

/**
 * Tier-4 permission backend (priority 40): Android 11+ (API 30+) Wireless Debugging
 * TLSv1.3 / SPAKE2 pairing state machine and pure-Java ADB TCP transport client.
 *
 * <p>Key engineering safeguards verified against upstream {@code libadb-android} &amp; {@code LADB} audits:
 * <ul>
 *   <li><b>Zero silent pairing</b>: {@link #probe(Context)} never initiates pairing or opens network sockets;
 *       pairing requires an explicit user-supplied {@link PairingConfig}.</li>
 *   <li><b>Per-session {@link SSLContext}</b>: every pairing/connect session constructs a fresh
 *       {@code SSLContext} from current {@link KeyMaterial}, avoiding the static singleton cache bug
 *       that breaks key rotation until process restart.</li>
 *   <li><b>Strict chunked {@code maxData} framing</b>: stream writes split payloads to {@code <= maxData}
 *       and await an explicit {@code A_OKAY} acknowledgement from {@code adbd} after every {@code A_WRTE}
 *       packet (fixing the upstream multi-chunk flow-control violation).</li>
 *   <li><b>Explicit timeouts</b>: socket connect, handshake, stream open, chunk writes, and command reads
 *       all enforce bounded deadlines and cleanly tear down transport state on failure.</li>
 * </ul>
 */
public final class WirelessAdbBackend implements PermissionBackend {

    public static final int MIN_WIRELESS_PAIRING_API = 30; // Android 11 (R)
    public static final String DISPLAY_NAME = "Wireless ADB (Android 11+ Local TCP)";
    public static final String PURPOSE_DISCLOSURE =
            "Connects to Android's built-in Wireless Debugging daemon over local TLSv1.3 ADB using "
                    + "an explicit user-entered pairing code (zero silent pairing). Provides Shell (UID 2000) "
                    + "commands, Game Mode control, and one-shot WRITE_SECURE_SETTINGS grant without "
                    + "requiring external Shizuku or native adb binaries.";

    public static final int A_SYNC = 0x434e5953;
    public static final int A_CNXN = 0x4e584e43;
    public static final int A_OPEN = 0x4e45504f;
    public static final int A_OKAY = 0x59414b4f;
    public static final int A_CLSE = 0x45534c43;
    public static final int A_WRTE = 0x45545257;
    public static final int A_AUTH = 0x48545541;
    public static final int A_STLS = 0x534c5453;

    public static final int A_VERSION = 0x01000000;
    public static final int A_VERSION_SKIP_CHECKSUM = 0x01000001;
    public static final int A_STLS_VERSION = 0x01000000;

    public static final int AUTH_TOKEN = 1;
    public static final int AUTH_SIGNATURE = 2;
    public static final int AUTH_RSAPUBLICKEY = 3;

    public static final int MAX_PAYLOAD_V1 = 4 * 1024;
    public static final int MAX_PAYLOAD_V2 = 256 * 1024;
    public static final int MAX_PAYLOAD_V3 = 1024 * 1024;
    public static final int HEADER_SIZE_BYTES = 24;

    public static final byte PAIRING_PROTOCOL_VERSION = 1;
    public static final byte PAIRING_TYPE_SPAKE2_MSG = 0;
    public static final byte PAIRING_TYPE_PEER_INFO = 1;
    public static final int PEER_INFO_SIZE = 8192;
    public static final byte PEER_INFO_TYPE_RSA_PUB_KEY = 0;
    public static final String ADB_EXPORT_LABEL = "adb-label\u0000";
    public static final int ADB_EXPORT_KEY_LEN = 64;

    private static final int ANDROID_PUBKEY_MODULUS_SIZE = 256; // 2048-bit RSA
    private static final int ANDROID_PUBKEY_MODULUS_WORDS = ANDROID_PUBKEY_MODULUS_SIZE / 4; // 64
    private static final int ANDROID_PUBKEY_ENCODED_SIZE = 12 + 2 * ANDROID_PUBKEY_MODULUS_SIZE; // 524

    private static final byte[] SHA1_PKCS1_PREFIX = new byte[]{
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
    };

    private static final Pattern PAIRING_CODE_PATTERN = Pattern.compile("^\\d{6}$");

    private static final Set<BackendCapability> CAPABILITIES = Collections.unmodifiableSet(
            EnumSet.of(
                    BackendCapability.READ_SETTINGS,
                    BackendCapability.WRITE_SYSTEM_SETTINGS,
                    BackendCapability.WRITE_SECURE_SETTINGS,
                    BackendCapability.WRITE_GLOBAL_SETTINGS,
                    BackendCapability.SHELL_EXEC,
                    BackendCapability.GAME_MODE_CMD,
                    BackendCapability.WM_DISPLAY_CONTROL,
                    BackendCapability.GRANT_SECURE_SETTINGS));

    /**
     * Explicit pairing and connection lifecycle state machine.
     */
    public enum PairingState {
        UNPAIRED,
        PAIRING_CONFIGURED,
        PAIRING_IN_PROGRESS,
        PAIRED,
        CONNECTING,
        CONNECTED,
        PAIRING_FAILED,
        DISCONNECTED
    }

    /**
     * Immutable TLSv1.3 / SPAKE2 pairing parameters supplied explicitly by the user.
     */
    public static final class PairingConfig {
        public final String host;
        public final int pairingPort;
        public final String pairingCode;
        public final String deviceName;
        public final long timeoutMs;
        public final int apiLevel;

        public PairingConfig(
                String host,
                int pairingPort,
                String pairingCode,
                String deviceName,
                long timeoutMs,
                int apiLevel) {
            if (host == null || host.trim().isEmpty()) {
                throw new IllegalArgumentException("host must not be empty");
            }
            if (pairingPort <= 0 || pairingPort > 65535) {
                throw new IllegalArgumentException("pairingPort out of range: " + pairingPort);
            }
            if (pairingCode == null || !PAIRING_CODE_PATTERN.matcher(pairingCode.trim()).matches()) {
                throw new IllegalArgumentException("pairingCode must be a 6-digit numeric code");
            }
            this.host = host.trim();
            this.pairingPort = pairingPort;
            this.pairingCode = pairingCode.trim();
            this.deviceName = (deviceName == null || deviceName.trim().isEmpty()) ? "smoothnya@local" : deviceName.trim();
            this.timeoutMs = PermissionCommandUtils.normalizeTimeoutMs(timeoutMs);
            this.apiLevel = apiLevel > 0 ? apiLevel : Build.VERSION.SDK_INT;
        }

        public boolean isLocalHost() {
            String lower = host.toLowerCase(Locale.US);
            return "127.0.0.1".equals(lower)
                    || "localhost".equals(lower)
                    || "::1".equals(lower)
                    || lower.startsWith("192.168.")
                    || lower.startsWith("10.")
                    || lower.startsWith("172.");
        }
    }

    /**
     * Immutable ADB TCP connection parameters.
     */
    public static final class ConnectionConfig {
        public final String host;
        public final int port;
        public final String deviceName;
        public final long connectTimeoutMs;
        public final long ioTimeoutMs;
        public final int maxPayloadBytes;
        public final boolean preferTls;

        public ConnectionConfig(
                String host,
                int port,
                String deviceName,
                long connectTimeoutMs,
                long ioTimeoutMs,
                int maxPayloadBytes,
                boolean preferTls) {
            if (host == null || host.trim().isEmpty()) {
                throw new IllegalArgumentException("host must not be empty");
            }
            if (port <= 0 || port > 65535) {
                throw new IllegalArgumentException("port out of range: " + port);
            }
            this.host = host.trim();
            this.port = port;
            this.deviceName = (deviceName == null || deviceName.trim().isEmpty()) ? "smoothnya@local" : deviceName.trim();
            this.connectTimeoutMs = PermissionCommandUtils.normalizeTimeoutMs(connectTimeoutMs);
            this.ioTimeoutMs = PermissionCommandUtils.normalizeTimeoutMs(ioTimeoutMs);
            this.maxPayloadBytes = maxPayloadBytes > 0
                    ? Math.min(maxPayloadBytes, MAX_PAYLOAD_V3)
                    : MAX_PAYLOAD_V3;
            this.preferTls = preferTls;
        }
    }

    /**
     * App-managed RSA keypair + self-signed X.509 certificate used for per-session TLSv1.3 &amp; ADB auth.
     */
    public static final class KeyMaterial {
        public final PrivateKey privateKey;
        public final X509Certificate certificate;
        public final RSAPublicKey publicKey;
        public final String deviceName;

        public KeyMaterial(
                PrivateKey privateKey,
                X509Certificate certificate,
                RSAPublicKey publicKey,
                String deviceName) {
            this.privateKey = Objects.requireNonNull(privateKey, "privateKey");
            this.certificate = Objects.requireNonNull(certificate, "certificate");
            this.publicKey = publicKey != null
                    ? publicKey
                    : (certificate.getPublicKey() instanceof RSAPublicKey rsa ? rsa : null);
            this.deviceName = (deviceName == null || deviceName.trim().isEmpty()) ? "smoothnya@local" : deviceName.trim();
        }
    }

    /**
     * Optional pluggable SPAKE2 + TLS keying material provider (supplied by {@code :app} when
     * Conscrypt/SPAKE2 native or JVM crypto is bundled) so {@code :core} stays dependency-free.
     */
    public interface Spake2PairingProvider {
        byte[] exportTlsKeyingMaterial(SSLSocket socket, String label, int length) throws IOException;

        byte[] performSpake2AndEncryptPeerInfo(
                byte[] pairingPasswordAndKeyingMaterial,
                DataInputStream in,
                DataOutputStream out,
                byte[] localPeerInfoPayload) throws IOException;
    }

    /**
     * Wire-level ADB protocol packet (24-byte LE header + optional payload).
     */
    public static final class AdbFrame {
        public final int command;
        public final int arg0;
        public final int arg1;
        public final int dataLength;
        public final int dataCheck;
        public final int magic;
        public final byte[] payload;

        public AdbFrame(int command, int arg0, int arg1, byte[] payload, boolean skipChecksum) {
            this.command = command;
            this.arg0 = arg0;
            this.arg1 = arg1;
            this.payload = payload != null ? Arrays.copyOf(payload, payload.length) : new byte[0];
            this.dataLength = this.payload.length;
            this.dataCheck = skipChecksum ? 0 : computeChecksum(this.payload);
            this.magic = ~command;
        }

        AdbFrame(int command, int arg0, int arg1, int dataLength, int dataCheck, int magic, byte[] payload) {
            this.command = command;
            this.arg0 = arg0;
            this.arg1 = arg1;
            this.dataLength = dataLength;
            this.dataCheck = dataCheck;
            this.magic = magic;
            this.payload = payload != null ? payload : new byte[0];
        }

        public byte[] toHeaderBytes() {
            ByteBuffer buf = ByteBuffer.allocate(HEADER_SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN);
            buf.putInt(command);
            buf.putInt(arg0);
            buf.putInt(arg1);
            buf.putInt(dataLength);
            buf.putInt(dataCheck);
            buf.putInt(magic);
            return buf.array();
        }

        public static int computeChecksum(byte[] data) {
            if (data == null) {
                return 0;
            }
            int sum = 0;
            for (byte b : data) {
                sum += (b & 0xFF);
            }
            return sum;
        }

        public static AdbFrame readFrom(InputStream in, int maxAllowedPayload) throws IOException {
            byte[] hdr = new byte[HEADER_SIZE_BYTES];
            readFully(in, hdr, 0, HEADER_SIZE_BYTES);
            ByteBuffer buf = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN);
            int cmd = buf.getInt();
            int arg0 = buf.getInt();
            int arg1 = buf.getInt();
            int len = buf.getInt();
            int check = buf.getInt();
            int magic = buf.getInt();
            if (magic != ~cmd) {
                throw new IOException("Invalid ADB frame magic: cmd=0x" + Integer.toHexString(cmd));
            }
            int limit = Math.max(MAX_PAYLOAD_V1, maxAllowedPayload);
            if (len < 0 || len > limit) {
                throw new IOException("ADB frame payload size out of bounds: " + len + " (max " + limit + ")");
            }
            byte[] payload = new byte[len];
            if (len > 0) {
                readFully(in, payload, 0, len);
            }
            return new AdbFrame(cmd, arg0, arg1, len, check, magic, payload);
        }

        public void writeTo(OutputStream out) throws IOException {
            out.write(toHeaderBytes());
            if (payload.length > 0) {
                out.write(payload);
            }
            out.flush();
        }

        private static void readFully(InputStream in, byte[] dst, int off, int len) throws IOException {
            int remaining = len;
            int pos = off;
            while (remaining > 0) {
                int n = in.read(dst, pos, remaining);
                if (n < 0) {
                    throw new EOFException("Unexpected EOF reading ADB frame");
                }
                pos += n;
                remaining -= n;
            }
        }
    }

    /**
     * Low-level frame transport abstraction (backed by TCP/TLS {@link Socket} in production,
     * and injectable for deterministic protocol &amp; flow-control unit testing).
     */
    interface AdbTransport extends Closeable {
        void connect(ConnectionConfig config, KeyMaterial keys) throws IOException;

        void sendFrame(AdbFrame frame) throws IOException;

        AdbFrame readFrame(int maxAllowedPayload) throws IOException;

        void upgradeToTls(ConnectionConfig config, KeyMaterial keys) throws IOException;

        void setSoTimeout(int timeoutMs) throws IOException;

        boolean isOpen();
    }

    interface TransportFactory {
        AdbTransport create();
    }

    interface DisconnectListener {
        void onDisconnected(BackendId id, String reason);
    }

    private static final class SocketAdbTransport implements AdbTransport {
        private Socket socket;
        private InputStream in;
        private OutputStream out;

        @Override
        public void connect(ConnectionConfig config, KeyMaterial keys) throws IOException {
            Socket s = new Socket();
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(config.host, config.port), (int) config.connectTimeoutMs);
            s.setSoTimeout((int) config.ioTimeoutMs);
            this.socket = s;
            this.in = s.getInputStream();
            this.out = s.getOutputStream();
        }

        @Override
        public void sendFrame(AdbFrame frame) throws IOException {
            OutputStream o = this.out;
            if (o == null) {
                throw new IOException("ADB transport is not connected");
            }
            frame.writeTo(o);
        }

        @Override
        public AdbFrame readFrame(int maxAllowedPayload) throws IOException {
            InputStream i = this.in;
            if (i == null) {
                throw new IOException("ADB transport is not connected");
            }
            return AdbFrame.readFrom(i, maxAllowedPayload);
        }

        @Override
        public void upgradeToTls(ConnectionConfig config, KeyMaterial keys) throws IOException {
            Socket base = this.socket;
            if (base == null || base.isClosed()) {
                throw new IOException("Cannot upgrade closed socket to TLS");
            }
            if (keys == null) {
                throw new IOException("KeyMaterial is required for Wireless ADB TLSv1.3 upgrade");
            }
            try {
                // Fresh SSLContext per session — never cached statically.
                SSLContext sslContext = createSessionSslContext(keys);
                SSLSocket tlsSocket = (SSLSocket) sslContext.getSocketFactory()
                        .createSocket(base, config.host, config.port, true);
                configureTls13IfSupported(tlsSocket);
                tlsSocket.setSoTimeout((int) config.ioTimeoutMs);
                tlsSocket.startHandshake();
                this.socket = tlsSocket;
                this.in = tlsSocket.getInputStream();
                this.out = tlsSocket.getOutputStream();
            } catch (GeneralSecurityException gse) {
                throw new IOException("Failed to initialize per-session TLSv1.3 SSLContext", gse);
            }
        }

        @Override
        public void setSoTimeout(int timeoutMs) throws IOException {
            Socket s = this.socket;
            if (s != null && !s.isClosed()) {
                s.setSoTimeout(Math.max(50, timeoutMs));
            }
        }

        @Override
        public boolean isOpen() {
            Socket s = this.socket;
            return s != null && s.isConnected() && !s.isClosed();
        }

        @Override
        public void close() throws IOException {
            Socket s = this.socket;
            this.socket = null;
            this.in = null;
            this.out = null;
            if (s != null) {
                s.close();
            }
        }
    }

    private final TransportFactory transportFactory;
    private final ExecutorService ioExecutor;
    private final AtomicInteger localStreamIdGen = new AtomicInteger(1);
    private final Object transportLock = new Object();

    private volatile BackendState state = BackendState.UNINITIALIZED;
    private volatile PairingState pairingState = PairingState.UNPAIRED;
    private volatile KeyMaterial keyMaterial;
    private volatile ConnectionConfig connectionConfig;
    private volatile Spake2PairingProvider spake2Provider;
    private volatile AdbTransport activeTransport;
    private volatile int negotiatedMaxData = MAX_PAYLOAD_V1;
    private volatile boolean skipChecksum = true;
    private volatile String peerBanner;
    private volatile String lastError;
    private volatile long lastCheckedMs;
    private volatile DisconnectListener disconnectListener;

    public WirelessAdbBackend() {
        this(SocketAdbTransport::new);
    }

    WirelessAdbBackend(TransportFactory transportFactory) {
        this.transportFactory = transportFactory != null ? transportFactory : SocketAdbTransport::new;
        this.ioExecutor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "smoothnya-wireless-adb");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * Creates a brand-new per-session {@link SSLContext} bound to {@code keys}.
     * Deliberately avoids any static cache so rotating RSA keypairs takes effect immediately.
     */
    public static SSLContext createSessionSslContext(KeyMaterial keys) throws GeneralSecurityException {
        Objects.requireNonNull(keys, "keys");
        SSLContext ctx;
        try {
            ctx = SSLContext.getInstance("TLSv1.3");
        } catch (GeneralSecurityException fallback) {
            ctx = SSLContext.getInstance("TLS");
        }
        X509ExtendedKeyManager keyManager = new X509ExtendedKeyManager() {
            private static final String ALIAS = "smoothnya-adb";

            @Override
            public String[] getClientAliases(String keyType, Principal[] issuers) {
                return "RSA".equalsIgnoreCase(keyType) ? new String[]{ALIAS} : null;
            }

            @Override
            public String chooseClientAlias(String[] keyType, Principal[] issuers, Socket socket) {
                if (keyType != null) {
                    for (String type : keyType) {
                        if ("RSA".equalsIgnoreCase(type)) {
                            return ALIAS;
                        }
                    }
                }
                return ALIAS;
            }

            @Override
            public String[] getServerAliases(String keyType, Principal[] issuers) {
                return null;
            }

            @Override
            public String chooseServerAlias(String keyType, Principal[] issuers, Socket socket) {
                return null;
            }

            @Override
            public X509Certificate[] getCertificateChain(String alias) {
                return ALIAS.equals(alias) ? new X509Certificate[]{keys.certificate} : null;
            }

            @Override
            public PrivateKey getPrivateKey(String alias) {
                return ALIAS.equals(alias) ? keys.privateKey : null;
            }
        };

        // Android Wireless Debugging adbd presents a self-signed ephemeral daemon cert authenticated
        // via SPAKE2 pairing / client RSA key authorization rather than public WebPKI CAs.
        X509TrustManager trustManager = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {}

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {}

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };

        ctx.init(new KeyManager[]{keyManager}, new TrustManager[]{trustManager}, new SecureRandom());
        return ctx;
    }

    /**
     * Encodes a 2048-bit RSA public key into Android's 524-byte little-endian {@code RSAPublicKey}
     * wire representation, Base64-encoded with trailing {@code " <deviceName>\0"}.
     */
    public static byte[] encodeAndroidRsaPublicKey(RSAPublicKey publicKey, String deviceName) {
        Objects.requireNonNull(publicKey, "publicKey");
        BigInteger modulus = publicKey.getModulus();
        BigInteger exponent = publicKey.getPublicExponent();
        if (modulus.bitLength() != 2048) {
            throw new IllegalArgumentException("ADB requires a 2048-bit RSA key, got " + modulus.bitLength());
        }
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger r = BigInteger.ONE.shiftLeft(ANDROID_PUBKEY_MODULUS_SIZE * 8);
        BigInteger rr = r.modPow(BigInteger.valueOf(2), modulus);
        int n0inv = modulus.mod(r32).modInverse(r32).negate().intValue();

        ByteBuffer buf = ByteBuffer.allocate(ANDROID_PUBKEY_ENCODED_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(ANDROID_PUBKEY_MODULUS_WORDS);
        buf.putInt(n0inv);
        buf.put(toLittleEndianFixed(modulus, ANDROID_PUBKEY_MODULUS_SIZE));
        buf.put(toLittleEndianFixed(rr, ANDROID_PUBKEY_MODULUS_SIZE));
        buf.putInt(exponent.intValue());

        String b64 = Base64.getEncoder().encodeToString(buf.array());
        String name = (deviceName == null || deviceName.isEmpty()) ? "smoothnya@local" : deviceName;
        return (b64 + " " + name + "\u0000").getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Builds the fixed 8192-byte ADB pairing {@code PeerInfo} struct containing the encoded RSA pubkey.
     */
    public static byte[] buildPairingPeerInfo(RSAPublicKey publicKey, String deviceName) {
        byte[] encodedKey = encodeAndroidRsaPublicKey(publicKey, deviceName);
        if (encodedKey.length > PEER_INFO_SIZE - 1) {
            throw new IllegalArgumentException("Encoded Android pubkey exceeds PeerInfo capacity");
        }
        byte[] peerInfo = new byte[PEER_INFO_SIZE];
        peerInfo[0] = PEER_INFO_TYPE_RSA_PUB_KEY;
        System.arraycopy(encodedKey, 0, peerInfo, 1, encodedKey.length);
        return peerInfo;
    }

    /**
     * Encodes the 6-byte big-endian ADB Wireless Pairing packet header.
     */
    public static byte[] encodePairingHeader(byte type, int payloadSize) {
        ByteBuffer hdr = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN);
        hdr.put(PAIRING_PROTOCOL_VERSION);
        hdr.put(type);
        hdr.putInt(payloadSize);
        return hdr.array();
    }

    public void setKeyMaterial(KeyMaterial keyMaterial) {
        this.keyMaterial = keyMaterial;
    }

    public void setConnectionConfig(ConnectionConfig config) {
        this.connectionConfig = config;
        if (config != null && pairingState == PairingState.UNPAIRED) {
            pairingState = PairingState.PAIRING_CONFIGURED;
        }
    }

    public void setSpake2PairingProvider(Spake2PairingProvider provider) {
        this.spake2Provider = provider;
    }

    public void markPairedForEndpoint(ConnectionConfig config) {
        this.connectionConfig = Objects.requireNonNull(config, "config");
        this.pairingState = PairingState.PAIRED;
        if (state != BackendState.CONNECTED) {
            state = BackendState.AVAILABLE;
        }
    }

    public PairingState getPairingState() {
        return pairingState;
    }

    public int getNegotiatedMaxData() {
        return negotiatedMaxData;
    }

    public String getPeerBanner() {
        return peerBanner;
    }

    void setDisconnectListener(DisconnectListener listener) {
        this.disconnectListener = listener;
    }

    /**
     * Explicitly pairs with Android 11+ Wireless Debugging using a user-supplied {@link PairingConfig}.
     * Never invoked automatically during {@link #probe(Context)}.
     */
    public ExecResult pairExplicitly(PairingConfig config) {
        long start = System.nanoTime();
        if (config == null) {
            return ExecResult.failure(BackendId.WIRELESS_ADB, "PairingConfig is required for explicit pairing", 0L);
        }
        if (config.apiLevel < MIN_WIRELESS_PAIRING_API) {
            pairingState = PairingState.PAIRING_FAILED;
            lastError = "Wireless ADB TLSv1.3/SPAKE2 pairing requires Android 11 (API 30)+; found API " + config.apiLevel;
            return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
        }
        if (!config.isLocalHost()) {
            pairingState = PairingState.PAIRING_FAILED;
            lastError = "Refusing wireless ADB pairing to non-local host: " + config.host;
            return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
        }
        KeyMaterial keys = this.keyMaterial;
        if (keys == null || keys.publicKey == null) {
            pairingState = PairingState.PAIRING_FAILED;
            lastError = "RSA KeyMaterial (2048-bit private key + X.509 certificate) must be configured before pairing";
            return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
        }
        Spake2PairingProvider provider = this.spake2Provider;
        if (provider == null) {
            pairingState = PairingState.PAIRING_CONFIGURED;
            lastError = "SPAKE2 pairing provider is not attached; supply Conscrypt/SPAKE2 bridge from :app";
            return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
        }

        pairingState = PairingState.PAIRING_IN_PROGRESS;
        Future<ExecResult> future = ioExecutor.submit(() -> {
            try (Socket raw = new Socket()) {
                raw.setTcpNoDelay(true);
                raw.connect(new InetSocketAddress(config.host, config.pairingPort), (int) config.timeoutMs);
                raw.setSoTimeout((int) config.timeoutMs);

                SSLContext sslContext = createSessionSslContext(keys);
                try (SSLSocket tls = (SSLSocket) sslContext.getSocketFactory()
                        .createSocket(raw, config.host, config.pairingPort, true)) {
                    configureTls13IfSupported(tls);
                    tls.setSoTimeout((int) config.timeoutMs);
                    tls.startHandshake();

                    byte[] exported = provider.exportTlsKeyingMaterial(tls, ADB_EXPORT_LABEL, ADB_EXPORT_KEY_LEN);
                    if (exported == null || exported.length != ADB_EXPORT_KEY_LEN) {
                        throw new IOException("TLS keying material export returned invalid length");
                    }
                    byte[] codeBytes = config.pairingCode.getBytes(StandardCharsets.UTF_8);
                    byte[] password = new byte[codeBytes.length + exported.length];
                    System.arraycopy(codeBytes, 0, password, 0, codeBytes.length);
                    System.arraycopy(exported, 0, password, codeBytes.length, exported.length);

                    byte[] peerInfo = buildPairingPeerInfo(keys.publicKey, config.deviceName);
                    DataInputStream in = new DataInputStream(tls.getInputStream());
                    DataOutputStream out = new DataOutputStream(tls.getOutputStream());
                    byte[] peerReply = provider.performSpake2AndEncryptPeerInfo(password, in, out, peerInfo);
                    if (peerReply == null || peerReply.length == 0) {
                        throw new IOException("Empty PeerInfo reply from adbd pairing daemon");
                    }
                    pairingState = PairingState.PAIRED;
                    state = BackendState.AVAILABLE;
                    lastError = null;
                    return ExecResult.success(
                            BackendId.WIRELESS_ADB,
                            "paired:" + config.host + ":" + config.pairingPort,
                            PermissionCommandUtils.elapsedMs(start));
                }
            } catch (Throwable t) {
                pairingState = PairingState.PAIRING_FAILED;
                state = BackendState.PERMISSION_DENIED;
                lastError = "Wireless ADB pairing failed: " + t.getMessage();
                return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
            }
        });

        try {
            return future.get(config.timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException te) {
            future.cancel(true);
            pairingState = PairingState.PAIRING_FAILED;
            lastError = "Wireless ADB pairing timed out after " + config.timeoutMs + "ms";
            return ExecResult.timeout(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
        } catch (InterruptedException ie) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            pairingState = PairingState.PAIRING_FAILED;
            lastError = "Wireless ADB pairing interrupted";
            return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
        } catch (Throwable t) {
            future.cancel(true);
            pairingState = PairingState.PAIRING_FAILED;
            lastError = "Wireless ADB pairing error: " + t.getMessage();
            return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
        }
    }

    @Override
    public BackendId getId() {
        return BackendId.WIRELESS_ADB;
    }

    @Override
    public String getDisplayName() {
        return DISPLAY_NAME;
    }

    @Override
    public String getPurposeDisclosure() {
        return PURPOSE_DISCLOSURE;
    }

    @Override
    public int getDefaultPriority() {
        return BackendId.WIRELESS_ADB.getDefaultPriority();
    }

    /**
     * Passive status check only — strictly zero silent pairing and zero unsolicited network I/O.
     */
    @Override
    public BackendState probe(Context context) {
        lastCheckedMs = System.currentTimeMillis();
        synchronized (transportLock) {
            if (activeTransport != null && activeTransport.isOpen() && state == BackendState.CONNECTED) {
                return BackendState.CONNECTED;
            }
            if (state == BackendState.CONNECTED) {
                state = BackendState.DISCONNECTED;
                pairingState = PairingState.DISCONNECTED;
                lastError = "Wireless ADB transport closed";
                return state;
            }
        }
        if (pairingState == PairingState.PAIRED && connectionConfig != null) {
            state = BackendState.AVAILABLE;
            return state;
        }
        if (pairingState == PairingState.DISCONNECTED && connectionConfig != null) {
            state = BackendState.DISCONNECTED;
            return state;
        }
        state = BackendState.PERMISSION_DENIED;
        lastError = "Wireless ADB is not paired/connected (explicit user pairing required)";
        return state;
    }

    /**
     * Connects to the configured and already-paired ADB endpoint with explicit timeout.
     * Refuses to silently pair if not yet paired.
     */
    @Override
    public BackendState initialize(Context context) {
        lastCheckedMs = System.currentTimeMillis();
        ConnectionConfig cfg = this.connectionConfig;
        if (cfg == null) {
            state = BackendState.PERMISSION_DENIED;
            lastError = "No Wireless ADB endpoint configured";
            return state;
        }
        if (pairingState != PairingState.PAIRED
                && pairingState != PairingState.DISCONNECTED
                && pairingState != PairingState.CONNECTED) {
            state = BackendState.PERMISSION_DENIED;
            lastError = "Wireless ADB pairing has not been completed (state=" + pairingState + ")";
            return state;
        }
        ExecResult res = connect(cfg);
        return res.isOk() ? BackendState.CONNECTED : state;
    }

    /**
     * Performs the ADB TCP/TLS handshake against {@code config}.
     */
    public ExecResult connect(ConnectionConfig config) {
        long start = System.nanoTime();
        if (config == null) {
            return ExecResult.failure(BackendId.WIRELESS_ADB, "ConnectionConfig is null", 0L);
        }
        this.connectionConfig = config;
        pairingState = PairingState.CONNECTING;

        Future<ExecResult> future = ioExecutor.submit(() -> {
            AdbTransport transport = transportFactory.create();
            try {
                transport.connect(config, keyMaterial);
                byte[] hostBanner = ("host::\u0000").getBytes(StandardCharsets.UTF_8);
                transport.sendFrame(new AdbFrame(
                        A_CNXN, A_VERSION_SKIP_CHECKSUM, config.maxPayloadBytes, hostBanner, true));

                boolean sentSignature = false;
                while (true) {
                    AdbFrame resp = transport.readFrame(config.maxPayloadBytes);
                    if (resp.command == A_STLS) {
                        transport.sendFrame(new AdbFrame(A_STLS, A_STLS_VERSION, 0, null, true));
                        transport.upgradeToTls(config, keyMaterial);
                    } else if (resp.command == A_AUTH && resp.arg0 == AUTH_TOKEN) {
                        KeyMaterial keys = this.keyMaterial;
                        if (keys == null) {
                            throw new SSLException("ADB daemon requested RSA auth but no KeyMaterial configured");
                        }
                        if (!sentSignature) {
                            byte[] sig = signAdbAuthToken(keys.privateKey, resp.payload);
                            transport.sendFrame(new AdbFrame(A_AUTH, AUTH_SIGNATURE, 0, sig, false));
                            sentSignature = true;
                        } else if (keys.publicKey != null) {
                            byte[] pub = encodeAndroidRsaPublicKey(keys.publicKey, keys.deviceName);
                            transport.sendFrame(new AdbFrame(A_AUTH, AUTH_RSAPUBLICKEY, 0, pub, false));
                        } else {
                            throw new SSLException("ADB RSA auth rejected and no public key available");
                        }
                    } else if (resp.command == A_CNXN) {
                        int peerVersion = resp.arg0;
                        int peerMax = resp.arg1 > 0 ? resp.arg1 : MAX_PAYLOAD_V1;
                        synchronized (transportLock) {
                            closeQuietly(activeTransport);
                            activeTransport = transport;
                            negotiatedMaxData = Math.max(256, Math.min(config.maxPayloadBytes, peerMax));
                            skipChecksum = peerVersion >= A_VERSION_SKIP_CHECKSUM;
                            peerBanner = new String(resp.payload, StandardCharsets.UTF_8).replace("\u0000", "");
                            state = BackendState.CONNECTED;
                            pairingState = PairingState.CONNECTED;
                            lastError = null;
                        }
                        return ExecResult.success(
                                BackendId.WIRELESS_ADB,
                                "connected:" + peerBanner,
                                PermissionCommandUtils.elapsedMs(start));
                    } else {
                        throw new IOException("Unexpected ADB handshake command: 0x" + Integer.toHexString(resp.command));
                    }
                }
            } catch (SSLException se) {
                closeQuietly(transport);
                state = BackendState.PERMISSION_DENIED;
                pairingState = PairingState.PAIRING_FAILED;
                lastError = "Wireless ADB TLS pairing/authentication required: " + se.getMessage();
                return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
            } catch (Throwable t) {
                closeQuietly(transport);
                state = BackendState.DISCONNECTED;
                pairingState = PairingState.DISCONNECTED;
                lastError = "Wireless ADB connect failed: " + t.getMessage();
                return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
            }
        });

        try {
            return future.get(config.connectTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException te) {
            future.cancel(true);
            state = BackendState.DISCONNECTED;
            pairingState = PairingState.DISCONNECTED;
            lastError = "Wireless ADB connect timed out after " + config.connectTimeoutMs + "ms";
            return ExecResult.timeout(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
        } catch (InterruptedException ie) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            state = BackendState.DISCONNECTED;
            pairingState = PairingState.DISCONNECTED;
            lastError = "Wireless ADB connect interrupted";
            return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
        } catch (Throwable t) {
            future.cancel(true);
            state = BackendState.ERROR;
            lastError = "Wireless ADB connect error: " + t.getMessage();
            return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
        }
    }

    /**
     * Writes an arbitrary byte payload onto an open ADB stream in strict chunks {@code <= negotiatedMaxData},
     * awaiting a matching {@code A_OKAY} acknowledgement from {@code adbd} after every single chunk.
     *
     * @return number of {@code A_WRTE} chunks transmitted and acknowledged
     */
    public int writeStreamChunked(int localId, int remoteId, byte[] payload, long timeoutMs) throws IOException {
        if (payload == null || payload.length == 0) {
            return 0;
        }
        synchronized (transportLock) {
            AdbTransport transport = requireOpenTransport();
            transport.setSoTimeout((int) PermissionCommandUtils.normalizeTimeoutMs(timeoutMs));
            int chunkSize = Math.max(1, negotiatedMaxData);
            int offset = 0;
            int chunks = 0;
            while (offset < payload.length) {
                int len = Math.min(chunkSize, payload.length - offset);
                byte[] chunk = Arrays.copyOfRange(payload, offset, offset + len);
                transport.sendFrame(new AdbFrame(A_WRTE, localId, remoteId, chunk, skipChecksum));
                chunks++;

                // Strict ADB flow control: wait for A_OKAY before sending the next A_WRTE chunk.
                while (true) {
                    AdbFrame ack = transport.readFrame(negotiatedMaxData);
                    if (ack.command == A_OKAY && ack.arg0 == remoteId && ack.arg1 == localId) {
                        break;
                    }
                    if (ack.command == A_CLSE && ack.arg1 == localId) {
                        throw new IOException("ADB peer closed stream during chunked write");
                    }
                    if (ack.command == A_WRTE && ack.arg1 == localId) {
                        transport.sendFrame(new AdbFrame(A_OKAY, localId, remoteId, null, skipChecksum));
                    }
                }
                offset += len;
            }
            return chunks;
        }
    }

    @Override
    public boolean isConnected() {
        synchronized (transportLock) {
            return state == BackendState.CONNECTED && activeTransport != null && activeTransport.isOpen();
        }
    }

    @Override
    public BackendState getState() {
        return state;
    }

    @Override
    public Set<BackendCapability> getCapabilities() {
        return CAPABILITIES;
    }

    @Override
    public ExecResult readSetting(Context context, SettingNamespace namespace, String key) {
        if (namespace == null || !PermissionCommandUtils.isValidSettingKey(key)) {
            return ExecResult.failure(BackendId.WIRELESS_ADB, "Invalid namespace or setting key", 0L);
        }
        ExecResult raw = executeShell(
                PermissionCommandUtils.buildSettingsGetCommand(namespace, key),
                PermissionCommandUtils.DEFAULT_TIMEOUT_MS);
        return PermissionCommandUtils.parseSettingsGetOutput(BackendId.WIRELESS_ADB, raw);
    }

    @Override
    public ExecResult writeSetting(Context context, SettingNamespace namespace, String key, String value) {
        if (namespace == null || !PermissionCommandUtils.isValidSettingKey(key)) {
            return ExecResult.failure(BackendId.WIRELESS_ADB, "Invalid namespace or setting key", 0L);
        }
        return executeShell(
                PermissionCommandUtils.buildSettingsPutCommand(namespace, key, value),
                PermissionCommandUtils.DEFAULT_TIMEOUT_MS);
    }

    @Override
    public ExecResult deleteSetting(Context context, SettingNamespace namespace, String key) {
        if (namespace == null || !PermissionCommandUtils.isValidSettingKey(key)) {
            return ExecResult.failure(BackendId.WIRELESS_ADB, "Invalid namespace or setting key", 0L);
        }
        return executeShell(
                PermissionCommandUtils.buildSettingsDeleteCommand(namespace, key),
                PermissionCommandUtils.DEFAULT_TIMEOUT_MS);
    }

    /**
     * One-shot grant of {@code WRITE_SECURE_SETTINGS} using this already-connected Wireless ADB channel.
     */
    public ExecResult grantWriteSecureSettingsOneShot(String packageName, long timeoutMs) {
        if (!PermissionCommandUtils.isValidPackageName(packageName)) {
            return ExecResult.failure(BackendId.WIRELESS_ADB, "Invalid Android package name: " + packageName, 0L);
        }
        return executeShell(PermissionCommandUtils.buildGrantWriteSecureSettingsCommand(packageName), timeoutMs);
    }

    @Override
    public ExecResult executeShell(String command, long timeoutMs) {
        long start = System.nanoTime();
        if (command == null || command.trim().isEmpty()) {
            return ExecResult.failure(BackendId.WIRELESS_ADB, "Shell command must not be empty", 0L);
        }
        if (!isConnected()) {
            return ExecResult.failure(BackendId.WIRELESS_ADB, "Wireless ADB is not connected", 0L);
        }
        long effectiveTimeout = PermissionCommandUtils.normalizeTimeoutMs(timeoutMs);
        String sentinel = "__SNYA_EC_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + "__:";
        String wrappedCmd = command + "; echo \"" + sentinel + "$?\"";

        Future<ExecResult> future = ioExecutor.submit(() -> runShellOverAdb(wrappedCmd, sentinel, effectiveTimeout, start));
        try {
            return future.get(effectiveTimeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException te) {
            future.cancel(true);
            handleTransportFailure("Wireless ADB shell command timed out after " + effectiveTimeout + "ms");
            return ExecResult.timeout(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
        } catch (InterruptedException ie) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            lastError = "Wireless ADB shell command interrupted";
            return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
        } catch (Throwable t) {
            future.cancel(true);
            handleTransportFailure("Wireless ADB shell execution failed: " + t.getMessage());
            return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(start));
        }
    }

    private ExecResult runShellOverAdb(String wrappedCmd, String sentinel, long timeoutMs, long startNanos) {
        synchronized (transportLock) {
            try {
                AdbTransport transport = requireOpenTransport();
                transport.setSoTimeout((int) timeoutMs);
                int localId = localStreamIdGen.getAndIncrement();
                byte[] openPayload = ("shell:" + wrappedCmd + "\u0000").getBytes(StandardCharsets.UTF_8);

                // If command exceeds negotiatedMaxData, open interactive shell: and stream chunks safely.
                int remoteId;
                if (openPayload.length <= negotiatedMaxData) {
                    transport.sendFrame(new AdbFrame(A_OPEN, localId, 0, openPayload, skipChecksum));
                    remoteId = awaitOpenOkay(transport, localId);
                } else {
                    byte[] shellOpen = "shell:\u0000".getBytes(StandardCharsets.UTF_8);
                    transport.sendFrame(new AdbFrame(A_OPEN, localId, 0, shellOpen, skipChecksum));
                    remoteId = awaitOpenOkay(transport, localId);
                    byte[] scriptBytes = (wrappedCmd + "\nexit\n").getBytes(StandardCharsets.UTF_8);
                    writeStreamChunked(localId, remoteId, scriptBytes, timeoutMs);
                }

                ByteArrayOutputStream output = new ByteArrayOutputStream();
                while (true) {
                    AdbFrame frame = transport.readFrame(negotiatedMaxData);
                    if (frame.command == A_WRTE && frame.arg1 == localId) {
                        int remaining = PermissionCommandUtils.MAX_STDOUT_BYTES - output.size();
                        if (remaining > 0 && frame.payload.length > 0) {
                            output.write(frame.payload, 0, Math.min(remaining, frame.payload.length));
                        }
                        transport.sendFrame(new AdbFrame(A_OKAY, localId, frame.arg0, null, skipChecksum));
                    } else if (frame.command == A_CLSE && frame.arg1 == localId) {
                        transport.sendFrame(new AdbFrame(A_CLSE, localId, frame.arg0, null, skipChecksum));
                        break;
                    } else if (frame.command == A_OKAY && frame.arg1 == localId) {
                        // Ignore duplicate/late OKAY on this stream.
                    }
                }

                String rawOut = output.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
                long elapsed = PermissionCommandUtils.elapsedMs(startNanos);
                int exitCode = 0;
                int markerIdx = rawOut.lastIndexOf(sentinel);
                String cleanedOut = rawOut;
                if (markerIdx >= 0) {
                    String after = rawOut.substring(markerIdx + sentinel.length()).trim();
                    int nl = after.indexOf('\n');
                    String codeStr = nl >= 0 ? after.substring(0, nl).trim() : after;
                    try {
                        exitCode = Integer.parseInt(codeStr);
                    } catch (NumberFormatException ignored) {
                        exitCode = -1;
                    }
                    cleanedOut = rawOut.substring(0, markerIdx);
                    if (cleanedOut.endsWith("\n")) {
                        cleanedOut = cleanedOut.substring(0, cleanedOut.length() - 1);
                    }
                }
                lastError = exitCode == 0 ? null : "Command exited with code " + exitCode;
                if (exitCode == 0) {
                    return ExecResult.success(BackendId.WIRELESS_ADB, 0, cleanedOut, "", elapsed);
                }
                return ExecResult.failure(BackendId.WIRELESS_ADB, exitCode, cleanedOut, "", lastError, elapsed);
            } catch (Throwable t) {
                handleTransportFailure("Wireless ADB I/O failure: " + t.getMessage());
                return ExecResult.failure(BackendId.WIRELESS_ADB, lastError, PermissionCommandUtils.elapsedMs(startNanos));
            }
        }
    }

    private int awaitOpenOkay(AdbTransport transport, int localId) throws IOException {
        while (true) {
            AdbFrame resp = transport.readFrame(negotiatedMaxData);
            if (resp.command == A_OKAY && resp.arg1 == localId) {
                return resp.arg0;
            }
            if (resp.command == A_CLSE && resp.arg1 == localId) {
                throw new IOException("ADB daemon rejected shell stream open (A_CLSE)");
            }
        }
    }

    @Override
    public ExecResult transactBinder(
            String serviceName, String descriptor, int txCode, byte[] payload, long timeoutMs) {
        return ExecResult.unsupported(
                BackendId.WIRELESS_ADB,
                "transactBinder",
                "Wireless ADB operates over TCP shell transport; use ShizukuBackend for Binder proxy calls");
    }

    @Override
    public void release() {
        synchronized (transportLock) {
            closeQuietly(activeTransport);
            activeTransport = null;
            if (state == BackendState.CONNECTED) {
                state = BackendState.DISCONNECTED;
                pairingState = PairingState.DISCONNECTED;
            }
        }
    }

    @Override
    public String getLastError() {
        return lastError;
    }

    @Override
    public BackendReport buildReport() {
        boolean connected = isConnected();
        return new BackendReport(
                getId(),
                getDisplayName(),
                state,
                getDefaultPriority(),
                connected,
                true,
                CAPABILITIES,
                getPurposeDisclosure(),
                lastError,
                lastCheckedMs,
                true);
    }

    private AdbTransport requireOpenTransport() throws IOException {
        AdbTransport t = this.activeTransport;
        if (t == null || !t.isOpen()) {
            throw new IOException("Wireless ADB transport is not open");
        }
        return t;
    }

    private void handleTransportFailure(String reason) {
        boolean wasConnected;
        synchronized (transportLock) {
            wasConnected = (state == BackendState.CONNECTED);
            closeQuietly(activeTransport);
            activeTransport = null;
            state = BackendState.DISCONNECTED;
            if (pairingState == PairingState.CONNECTED || pairingState == PairingState.CONNECTING) {
                pairingState = PairingState.DISCONNECTED;
            }
            lastError = reason;
        }
        DisconnectListener listener = this.disconnectListener;
        if (wasConnected && listener != null) {
            listener.onDisconnected(BackendId.WIRELESS_ADB, reason);
        }
    }

    private static void configureTls13IfSupported(SSLSocket socket) {
        String[] supported = socket.getSupportedProtocols();
        if (supported != null) {
            for (String p : supported) {
                if ("TLSv1.3".equals(p)) {
                    socket.setEnabledProtocols(new String[]{"TLSv1.3"});
                    return;
                }
            }
        }
    }

    private static byte[] signAdbAuthToken(PrivateKey privateKey, byte[] token) throws GeneralSecurityException {
        if (token == null || token.length != 20) {
            throw new GeneralSecurityException("Invalid ADB auth token length");
        }
        // PKCS#1 v1.5 type-1 block padding (256 bytes for 2048-bit RSA) around SHA-1 DigestInfo + 20-byte token.
        int keyBytes = 256;
        int payloadLen = SHA1_PKCS1_PREFIX.length + token.length;
        byte[] padded = new byte[keyBytes];
        padded[0] = 0x00;
        padded[1] = 0x01;
        int padEnd = keyBytes - payloadLen - 1;
        Arrays.fill(padded, 2, padEnd, (byte) 0xFF);
        padded[padEnd] = 0x00;
        System.arraycopy(SHA1_PKCS1_PREFIX, 0, padded, padEnd + 1, SHA1_PKCS1_PREFIX.length);
        System.arraycopy(token, 0, padded, padEnd + 1 + SHA1_PKCS1_PREFIX.length, token.length);

        Cipher cipher = Cipher.getInstance("RSA/ECB/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, privateKey);
        return cipher.doFinal(padded);
    }

    private static byte[] toLittleEndianFixed(BigInteger value, int size) {
        byte[] bigEndian = value.toByteArray();
        byte[] out = new byte[size];
        int srcStart = (bigEndian.length > 1 && bigEndian[0] == 0) ? 1 : 0;
        int copyLen = Math.min(size, bigEndian.length - srcStart);
        for (int i = 0; i < copyLen; i++) {
            out[i] = bigEndian[bigEndian.length - 1 - i];
        }
        return out;
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException ignored) {
            // Best-effort close.
        }
    }
}
