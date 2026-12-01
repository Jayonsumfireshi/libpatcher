package com.gfxhook.patcher;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Adds DT_NEEDED "libgfxhook.so" to an arm64 ELF .so, in place, without changing its size. */
public final class Patcher {
    private static final byte[] NEW = "libgfxhook.so\0".getBytes(StandardCharsets.ISO_8859_1);

    public static final class Fail extends Exception {
        public Fail(String m) { super(m); }
    }

    /** Patches d in place. Returns the name of the unused symbol whose string space was reused. */
    public static String patch(byte[] d) throws Fail {
        if (d.length < 64 || d[0] != 0x7f || d[1] != 'E' || d[2] != 'L' || d[3] != 'F' || d[4] != 2)
            throw new Fail("Not a 64-bit ELF .so file.");
        ByteBuffer b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
        if ((b.getShort(0x12) & 0xffff) != 183) throw new Fail("Not an arm64 .so file.");
        long phoff = b.getLong(0x20);
        int phentsize = b.getShort(0x36) & 0xffff, phnum = b.getShort(0x38) & 0xffff;

        List<long[]> loads = new ArrayList<>();
        long dynOff = -1, dynSz = 0;
        for (int i = 0; i < phnum; i++) {
            int p = (int) (phoff + (long) i * phentsize);
            int type = b.getInt(p);
            long off = b.getLong(p + 8), va = b.getLong(p + 16), fs = b.getLong(p + 32);
            if (type == 1) loads.add(new long[]{va, off, fs});
            if (type == 2) { dynOff = off; dynSz = fs; }
        }
        if (dynOff < 0) throw new Fail("No dynamic section.");

        int n = (int) (dynSz / 16);
        long[] tag = new long[n], val = new long[n];
        for (int i = 0; i < n; i++) {
            tag[i] = b.getLong((int) dynOff + i * 16);
            val[i] = b.getLong((int) dynOff + i * 16 + 8);
        }
        Map<Long, Long> tags = new HashMap<>();
        int nul = -1;
        for (int i = 0; i < n; i++) {
            if (tag[i] == 0) { nul = i; break; }
            tags.putIfAbsent(tag[i], val[i]);
        }
        if (nul < 0 || !tags.containsKey(5L) || !tags.containsKey(6L) || !tags.containsKey(10L))
            throw new Fail("Unexpected dynamic section layout.");
        int strtab = v2o(loads, tags.get(5L)), symtab = v2o(loads, tags.get(6L));
        long strsz = tags.get(10L);

        for (int i = 0; i < nul; i++) {
            if (tag[i] == 1 && regionEq(d, strtab + (int) val[i], NEW, 14))
                throw new Fail("Already patched - nothing to do.");
        }
        if (!(nul + 1 < n && tag[nul + 1] == 0))
            throw new Fail("This lib has no spare slot in its dynamic section.");

        int nsym = (strtab - symtab) / 24;
        if (nsym <= 0 || nsym > 5_000_000) throw new Fail("Unexpected symbol table layout.");

        HashSet<Integer> used = new HashSet<>();
        long[][] rel = {{7, 8}, {23, 2}};
        for (long[] r : rel) {
            if (tags.containsKey(r[0]) && tags.containsKey(r[1])) {
                int ro = v2o(loads, tags.get(r[0]));
                long cnt = tags.get(r[1]) / 24;
                for (long k = 0; k < cnt; k++)
                    used.add((int) (b.getLong((int) (ro + k * 24 + 8)) >>> 32));
            }
        }

        int[] nameOff = new int[nsym];
        int[] shn = new int[nsym];
        TreeSet<Integer> offs = new TreeSet<>();
        for (int k = 0; k < nsym; k++) {
            int s = symtab + k * 24;
            nameOff[k] = b.getInt(s);
            shn[k] = b.getShort(s + 6) & 0xffff;
            offs.add(nameOff[k]);
        }

        int chosen = -1;
        String chosenName = null;
        for (int k = 0; k < nsym; k++) {
            int no = nameOff[k];
            if (shn[k] == 0 || used.contains(k) || no == 0 || no >= strsz) continue;
            int s = strtab + no, e = s;
            while (e < d.length && d[e] != 0) e++;
            int len = e - s;
            if (len < NEW.length + 1) continue;
            String nm = new String(d, s, len, StandardCharsets.ISO_8859_1);
            if (nm.startsWith("Java_") || nm.startsWith("JNI_") || nm.startsWith("_JNI")) continue;
            Integer h = offs.higher(no);
            if (h != null && h < no + NEW.length) continue;
            chosen = no;
            chosenName = nm;
            break;
        }
        if (chosen < 0) throw new Fail("No unused symbol name to reuse as string space.");

        System.arraycopy(NEW, 0, d, strtab + chosen, NEW.length);
        b.putLong((int) dynOff + nul * 16, 1L);
        b.putLong((int) dynOff + nul * 16 + 8, chosen);
        return chosenName;
    }

    private static boolean regionEq(byte[] d, int at, byte[] x, int len) {
        if (at < 0 || at + len > d.length) return false;
        return Arrays.equals(Arrays.copyOfRange(d, at, at + len), Arrays.copyOf(x, len));
    }

    private static int v2o(List<long[]> loads, long v) throws Fail {
        for (long[] l : loads)
            if (l[0] <= v && v < l[0] + l[2]) return (int) (l[1] + v - l[0]);
        throw new Fail("Bad address in dynamic section.");
    }
                }
