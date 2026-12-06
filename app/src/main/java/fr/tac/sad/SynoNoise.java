package fr.tac.sad;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Poignée de main « Noise_IK_25519_ChaChaPoly_BLAKE2b » utilisée par DSM 7.2+ à la connexion (paramètre ik_message)
 * et pour l'en-tête X-SYNO-HASH des requêtes. Sans elle, DSM limite les droits de la session (erreur 105 sur la
 * gestion des utilisateurs). Implémentation autonome (aucune bibliothèque) : X25519, ChaCha20-Poly1305, BLAKE2b.
 */
final class SynoNoise {
    private static final byte[] NAME = "Noise_IK_25519_ChaChaPoly_BLAKE2b".getBytes(StandardCharsets.US_ASCII);

    private byte[] ck, h, k;          // état symétrique
    private long n;
    private byte[] ePriv, sPriv, rs;
    private byte[] sendKey;           // après la poignée de main
    private long sendN;
    private String hashB64;

    /** Message 1 (initiateur → DSM) à partir de la clé publique du serveur (cookie _SSID). */
    String start(byte[] serverStatic, byte[] payload) {
        SecureRandom r = new SecureRandom();
        sPriv = new byte[32];
        ePriv = new byte[32];
        r.nextBytes(sPriv);
        r.nextBytes(ePriv);
        return b64(write1(serverStatic, payload));
    }

    byte[] write1(byte[] serverStatic, byte[] payload) {
        rs = serverStatic.clone();
        h = new byte[64];
        System.arraycopy(NAME, 0, h, 0, NAME.length);
        ck = h.clone();
        k = null;
        mixHash(new byte[0]);          // prologue vide
        mixHash(rs);                   // pré-message <- s
        byte[] ePub = X25519.pub(ePriv);
        mixHash(ePub);                 // e
        mixKey(X25519.dh(ePriv, rs));  // es
        byte[] encS = encryptAndHash(X25519.pub(sPriv));   // s
        mixKey(X25519.dh(sPriv, rs));  // ss
        byte[] encP = encryptAndHash(payload);
        return cat(ePub, encS, encP);
    }

    /** Message 2 (réponse de DSM, champ ik_message) : termine la poignée de main. */
    void finish(String ikMessage) throws Exception {
        byte[] m = unb64(ikMessage);
        if (m.length < 32) throw new IllegalArgumentException("ik_message trop court");
        byte[] re = Arrays.copyOfRange(m, 0, 32);
        mixHash(re);                       // e
        mixKey(X25519.dh(ePriv, re));      // ee
        mixKey(X25519.dh(sPriv, re));      // se
        decryptAndHash(Arrays.copyOfRange(m, 32, m.length));
        byte[][] t = hkdf(ck, new byte[0], 2);
        sendKey = Arrays.copyOf(t[0], 32);
        sendN = 0;
        hashB64 = b64(h);
    }

    boolean ready() {
        return sendKey != null;
    }

    /** Valeur de l'en-tête X-SYNO-HASH (une par requête). */
    String requestHash() {
        long nonce = sendN;
        byte[] tag = ChaChaPoly.seal(sendKey, sendN++, new byte[0], new byte[0]);
        return hashB64.substring(0, Math.min(8, hashB64.length())) + b64(tag) + "." + b64(String.valueOf(nonce).getBytes(StandardCharsets.US_ASCII));
    }

    // ---------- état symétrique Noise ----------
    private void mixHash(byte[] d) {
        h = Blake2b.hash(cat(h, d));
    }

    private void mixKey(byte[] ikm) {
        byte[][] t = hkdf(ck, ikm, 2);
        ck = t[0];
        k = Arrays.copyOf(t[1], 32);
        n = 0;
    }

    private byte[] encryptAndHash(byte[] p) {
        byte[] c = k == null ? p : ChaChaPoly.seal(k, n++, h, p);
        mixHash(c);
        return c;
    }

    private byte[] decryptAndHash(byte[] c) throws Exception {
        byte[] p = k == null ? c : ChaChaPoly.open(k, n++, h, c);
        mixHash(c);
        return p;
    }

    private static byte[][] hkdf(byte[] chainKey, byte[] ikm, int outs) {
        byte[] temp = hmac(chainKey, ikm);
        byte[] o1 = hmac(temp, new byte[]{1});
        byte[] o2 = hmac(temp, cat(o1, new byte[]{2}));
        return new byte[][]{o1, o2};
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        byte[] k = key.length > 128 ? Blake2b.hash(key) : key;
        byte[] ipad = new byte[128], opad = new byte[128];
        for (int i = 0; i < 128; i++) {
            byte b = i < k.length ? k[i] : 0;
            ipad[i] = (byte) (b ^ 0x36);
            opad[i] = (byte) (b ^ 0x5c);
        }
        return Blake2b.hash(cat(opad, Blake2b.hash(cat(ipad, data))));
    }

    static byte[] cat(byte[]... parts) {
        int len = 0;
        for (byte[] p : parts) len += p.length;
        byte[] o = new byte[len];
        int i = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, o, i, p.length);
            i += p.length;
        }
        return o;
    }

    /** Base64 « cookie » de DSM : -_ à la place de +/, sans =. */
    static String b64(byte[] b) {
        return android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP).replace('+', '-').replace('/', '_').replaceAll("=+$", "");
    }

    static byte[] unb64(String s) {
        String t = s.trim().replace('-', '+').replace('_', '/');
        while (t.length() % 4 != 0) t += "=";
        return android.util.Base64.decode(t, android.util.Base64.DEFAULT);
    }

    // ---------- BLAKE2b-512 ----------
    static final class Blake2b {
        private static final long[] IV = {0x6a09e667f3bcc908L, 0xbb67ae8584caa73bL, 0x3c6ef372fe94f82bL, 0xa54ff53a5f1d36f1L,
                0x510e527fade682d1L, 0x9b05688c2b3e6c1fL, 0x1f83d9abfb41bd6bL, 0x5be0cd19137e2179L};
        private static final int[][] S = {
                {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15}, {14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3},
                {11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4}, {7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8},
                {9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13}, {2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9},
                {12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11}, {13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10},
                {6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5}, {10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0}};

        static byte[] hash(byte[] in) {
            long[] hh = IV.clone();
            hh[0] ^= 0x01010000L ^ 64;
            int blocks = Math.max(1, (in.length + 127) / 128);
            for (int b = 0; b < blocks; b++) {
                byte[] blk = new byte[128];
                int off = b * 128, len = Math.min(128, in.length - off);
                if (len > 0) System.arraycopy(in, off, blk, 0, len);
                boolean last = b == blocks - 1;
                compress(hh, blk, last ? in.length : (long) (b + 1) * 128, last);
            }
            byte[] out = new byte[64];
            for (int i = 0; i < 64; i++) out[i] = (byte) (hh[i / 8] >>> (8 * (i % 8)));
            return out;
        }

        private static void compress(long[] hh, byte[] blk, long t, boolean last) {
            long[] m = new long[16], v = new long[16];
            for (int i = 0; i < 16; i++) for (int j = 7; j >= 0; j--) m[i] = (m[i] << 8) | (blk[i * 8 + j] & 0xff);
            System.arraycopy(hh, 0, v, 0, 8);
            System.arraycopy(IV, 0, v, 8, 8);
            v[12] ^= t;
            if (last) v[14] = ~v[14];
            for (int r = 0; r < 12; r++) {
                int[] s = S[r % 10];
                g(v, 0, 4, 8, 12, m[s[0]], m[s[1]]);
                g(v, 1, 5, 9, 13, m[s[2]], m[s[3]]);
                g(v, 2, 6, 10, 14, m[s[4]], m[s[5]]);
                g(v, 3, 7, 11, 15, m[s[6]], m[s[7]]);
                g(v, 0, 5, 10, 15, m[s[8]], m[s[9]]);
                g(v, 1, 6, 11, 12, m[s[10]], m[s[11]]);
                g(v, 2, 7, 8, 13, m[s[12]], m[s[13]]);
                g(v, 3, 4, 9, 14, m[s[14]], m[s[15]]);
            }
            for (int i = 0; i < 8; i++) hh[i] ^= v[i] ^ v[i + 8];
        }

        private static void g(long[] v, int a, int b, int c, int d, long x, long y) {
            v[a] = v[a] + v[b] + x;
            v[d] = Long.rotateRight(v[d] ^ v[a], 32);
            v[c] = v[c] + v[d];
            v[b] = Long.rotateRight(v[b] ^ v[c], 24);
            v[a] = v[a] + v[b] + y;
            v[d] = Long.rotateRight(v[d] ^ v[a], 16);
            v[c] = v[c] + v[d];
            v[b] = Long.rotateRight(v[b] ^ v[c], 63);
        }
    }

    // ---------- X25519 (RFC 7748) ----------
    static final class X25519 {
        private static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
        private static final BigInteger A24 = BigInteger.valueOf(121665);

        static byte[] pub(byte[] priv) {
            byte[] nine = new byte[32];
            nine[0] = 9;
            return dh(priv, nine);
        }

        static byte[] dh(byte[] priv, byte[] pubKey) {
            byte[] kk = priv.clone();
            kk[0] &= (byte) 248;
            kk[31] &= 127;
            kk[31] |= 64;
            byte[] u = pubKey.clone();
            u[31] &= 127;
            BigInteger x1 = le(u).mod(P), x2 = BigInteger.ONE, z2 = BigInteger.ZERO, x3 = x1, z3 = BigInteger.ONE;
            int swap = 0;
            BigInteger scalar = le(kk);
            for (int t = 254; t >= 0; t--) {
                int bit = scalar.testBit(t) ? 1 : 0;
                swap ^= bit;
                if (swap == 1) {
                    BigInteger tmp = x2; x2 = x3; x3 = tmp;
                    tmp = z2; z2 = z3; z3 = tmp;
                }
                swap = bit;
                BigInteger a = x2.add(z2).mod(P), aa = a.multiply(a).mod(P), b = x2.subtract(z2).mod(P), bb = b.multiply(b).mod(P);
                BigInteger e = aa.subtract(bb).mod(P), c = x3.add(z3).mod(P), d = x3.subtract(z3).mod(P);
                BigInteger da = d.multiply(a).mod(P), cb = c.multiply(b).mod(P);
                x3 = da.add(cb).pow(2).mod(P);
                z3 = x1.multiply(da.subtract(cb).pow(2)).mod(P);
                x2 = aa.multiply(bb).mod(P);
                z2 = e.multiply(aa.add(A24.multiply(e))).mod(P);
            }
            if (swap == 1) {
                x2 = x3;
                z2 = z3;
            }
            return toLe(x2.multiply(z2.modPow(P.subtract(BigInteger.valueOf(2)), P)).mod(P), 32);
        }
    }

    static BigInteger le(byte[] b) {
        byte[] r = new byte[b.length + 1];
        for (int i = 0; i < b.length; i++) r[b.length - i] = b[i];
        return new BigInteger(r);
    }

    static byte[] toLe(BigInteger v, int len) {
        byte[] be = v.toByteArray(), o = new byte[len];
        for (int i = 0; i < len && i < be.length; i++) o[i] = be[be.length - 1 - i];
        return o;
    }

    // ---------- ChaCha20-Poly1305 (RFC 8439, nonce Noise : 4 zéros + compteur 64 bits LE) ----------
    static final class ChaChaPoly {
        static byte[] seal(byte[] key, long n, byte[] ad, byte[] plain) {
            byte[] nonce = nonce(n);
            byte[] c = xor(key, nonce, 1, plain);
            return cat(c, tag(key, nonce, ad, c));
        }

        static byte[] open(byte[] key, long n, byte[] ad, byte[] ct) throws Exception {
            if (ct.length < 16) throw new IllegalArgumentException("message chiffré trop court");
            byte[] nonce = nonce(n);
            byte[] c = Arrays.copyOf(ct, ct.length - 16);
            byte[] t = tag(key, nonce, ad, c);
            if (!java.security.MessageDigest.isEqual(t, Arrays.copyOfRange(ct, ct.length - 16, ct.length)))
                throw new SecurityException("authentification Noise invalide");
            return xor(key, nonce, 1, c);
        }

        private static byte[] nonce(long n) {
            byte[] b = new byte[12];
            for (int i = 0; i < 8; i++) b[4 + i] = (byte) (n >>> (8 * i));
            return b;
        }

        private static byte[] tag(byte[] key, byte[] nonce, byte[] ad, byte[] c) {
            byte[] otk = Arrays.copyOf(block(key, nonce, 0), 32);
            byte[] lens = new byte[16];
            for (int i = 0; i < 8; i++) {
                lens[i] = (byte) ((long) ad.length >>> (8 * i));
                lens[8 + i] = (byte) ((long) c.length >>> (8 * i));
            }
            return poly(otk, cat(pad16(ad), pad16(c), lens));
        }

        private static byte[] pad16(byte[] b) {
            return b.length % 16 == 0 ? b : Arrays.copyOf(b, b.length + 16 - b.length % 16);
        }

        private static byte[] poly(byte[] key, byte[] msg) {
            byte[] rb = Arrays.copyOf(key, 16);
            rb[3] &= 15; rb[7] &= 15; rb[11] &= 15; rb[15] &= 15;
            rb[4] &= (byte) 252; rb[8] &= (byte) 252; rb[12] &= (byte) 252;
            BigInteger r = le(rb), s = le(Arrays.copyOfRange(key, 16, 32));
            BigInteger p = BigInteger.ONE.shiftLeft(130).subtract(BigInteger.valueOf(5)), acc = BigInteger.ZERO;
            for (int i = 0; i < msg.length; i += 16) {
                byte[] blk = Arrays.copyOfRange(msg, i, Math.min(msg.length, i + 16));
                byte[] withOne = Arrays.copyOf(blk, blk.length + 1);
                withOne[blk.length] = 1;
                acc = acc.add(le(withOne)).multiply(r).mod(p);
            }
            return toLe(acc.add(s), 16);
        }

        private static byte[] xor(byte[] key, byte[] nonce, int counter, byte[] in) {
            byte[] out = new byte[in.length];
            for (int i = 0; i < in.length; i += 64) {
                byte[] ks = block(key, nonce, counter++);
                for (int j = 0; j < 64 && i + j < in.length; j++) out[i + j] = (byte) (in[i + j] ^ ks[j]);
            }
            return out;
        }

        private static byte[] block(byte[] key, byte[] nonce, int counter) {
            int[] st = new int[16];
            st[0] = 0x61707865; st[1] = 0x3320646e; st[2] = 0x79622d32; st[3] = 0x6b206574;
            for (int i = 0; i < 8; i++) st[4 + i] = le32(key, i * 4);
            st[12] = counter;
            for (int i = 0; i < 3; i++) st[13 + i] = le32(nonce, i * 4);
            int[] x = st.clone();
            for (int i = 0; i < 10; i++) {
                qr(x, 0, 4, 8, 12); qr(x, 1, 5, 9, 13); qr(x, 2, 6, 10, 14); qr(x, 3, 7, 11, 15);
                qr(x, 0, 5, 10, 15); qr(x, 1, 6, 11, 12); qr(x, 2, 7, 8, 13); qr(x, 3, 4, 9, 14);
            }
            byte[] o = new byte[64];
            for (int i = 0; i < 16; i++) {
                int v = x[i] + st[i];
                for (int j = 0; j < 4; j++) o[i * 4 + j] = (byte) (v >>> (8 * j));
            }
            return o;
        }

        private static void qr(int[] x, int a, int b, int c, int d) {
            x[a] += x[b]; x[d] = Integer.rotateLeft(x[d] ^ x[a], 16);
            x[c] += x[d]; x[b] = Integer.rotateLeft(x[b] ^ x[c], 12);
            x[a] += x[b]; x[d] = Integer.rotateLeft(x[d] ^ x[a], 8);
            x[c] += x[d]; x[b] = Integer.rotateLeft(x[b] ^ x[c], 7);
        }

        private static int le32(byte[] b, int o) {
            return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8 | (b[o + 2] & 0xff) << 16 | (b[o + 3] & 0xff) << 24;
        }
    }
}
