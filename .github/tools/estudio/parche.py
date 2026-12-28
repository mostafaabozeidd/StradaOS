"""Estudio (no toca la app): copia OfflineMap.java con los topes como parámetros y contadores."""
import sys
s = open(sys.argv[1], encoding='utf-8').read()


def r(a, b):
    global s
    assert s.count(a) == 1, (s.count(a), a)
    s = s.replace(a, b)


r("blocksLoaded >= 120 || nNodes >= 85000", "blocksLoaded >= X_BLK || nNodes >= X_NOD")
r("pq.isEmpty() && exp < 75000 && System.currentTimeMillis() < deadline", "pq.isEmpty() && exp < X_EXP && System.currentTimeMillis() < deadline")
r("System.currentTimeMillis() + 3500L", "System.currentTimeMillis() + 120000L")
r("    private final class CorridorGraph {\n", "    static int X_BLK = 120, X_NOD = 85000, X_EXP = 75000, X_RANK = -1; static double X_NEAR = 0; static String X_OUT = \"\"; static boolean X_MEM;\n    static double[] X_A, X_B;\n    private final class CorridorGraph {\n")
r("                if (rank < 0 || blocked) { blk.p = end; continue; }\n", "                if (rank < 0 || blocked || far && rank < X_RANK) { blk.p = end; continue; }\n")
r("            Buf blk = new Buf(data);\n            if (debug) blk.str(32);\n            int rows = sub.zMax - sub.zMin + 1;\n            int maxPois",
  "            double mLa = (tLat + bLat) / 2, mLo = (tLon + rLon) / 2;\n            boolean far = X_RANK >= 0 && distM(mLa, mLo, X_A[0], X_A[1]) > X_NEAR && distM(mLa, mLo, X_B[0], X_B[1]) > X_NEAR;\n"
  "            Buf blk = new Buf(data);\n            if (debug) blk.str(32);\n            int rows = sub.zMax - sub.zMin + 1;\n            int maxPois")
r("            CorridorGraph g = new CorridorGraph(detail, r0, r1, c0, c1);\n", "            X_A = new double[]{la1, lo1}; X_B = new double[]{la2, lo2};\n            CorridorGraph g = new CorridorGraph(detail, r0, r1, c0, c1);\n")
r("            if (reached < 0) {", "            X_OUT = g.nNodes + \" \" + g.blocksLoaded + \" \" + exp;\n            if (X_MEM) { System.gc(); Runtime q = Runtime.getRuntime(); X_OUT += \" \" + (q.totalMemory() - q.freeMemory()) / 1048576; if (g.nNodes < 0 || prevE == null) return null; }\n            if (reached < 0) {")
open(sys.argv[2], 'w', encoding='utf-8').write(s)
