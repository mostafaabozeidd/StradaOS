package com.stradaos.launcher;

import java.io.File;

/** Estudio: hasta dónde llegan las rutas sin conexión según el tope de calles, y cuánto cuestan. */
public class Estudio {
    static final double[][] TO = {{30.0561, 31.3300}, {30.0131, 31.2089}, {30.0870, 31.3200}, {30.0074, 31.4913}, {29.8500, 31.3340}, {29.9668, 30.9500},
        {30.2280, 31.4790}, {30.4660, 31.1850}, {30.2960, 31.7420}, {30.1219, 31.4056}};

    public static void main(String[] a) throws Exception {
        OfflineMap m = OfflineMap.open(new File(a[0]));
        int[][] v = {{85, 120, 75, -1, 0}, {170, 250, 150, -1, 0}, {350, 600, 350, -1, 0}, {800, 2000, 800, -1, 0}, {3000, 9000, 3000, -1, 0},
            {85, 120, 75, 5, 3}, {85, 400, 75, 5, 3}, {150, 600, 150, 5, 3}, {300, 2000, 300, 5, 3}, {85, 600, 75, 6, 3}, {150, 1000, 150, 6, 3}, {300, 2000, 300, 6, 3}};
        for (int[] c : v) {
            OfflineMap.X_NOD = c[0] * 1000; OfflineMap.X_BLK = c[1]; OfflineMap.X_EXP = c[2] * 1000; OfflineMap.X_RANK = c[3]; OfflineMap.X_NEAR = c[4] * 1000;
            System.out.println("## nodos " + c[0] + "k bloques " + c[1] + (c[3] < 0 ? " todas las calles" : " solo rango>=" + c[3] + " a mas de " + c[4] + " km"));
            for (double[] d : TO) for (int rev = 0; rev < 2; rev++) {
                double la1 = rev == 0 ? 30.0444 : d[0], lo1 = rev == 0 ? 31.2357 : d[1], la2 = rev == 0 ? d[0] : 30.0444, lo2 = rev == 0 ? d[1] : 31.2357;
                int[] why = new int[1];
                OfflineMap.RawRoute r = null;
                long ms = Long.MAX_VALUE;
                OfflineMap.X_MEM = false;
                for (int i = 0; i < 2; i++) {
                    long t = System.nanoTime();
                    r = m.routeOffline(la1, lo1, la2, lo2, false, false, why);
                    ms = Math.min(ms, (System.nanoTime() - t) / 1000000);
                }
                OfflineMap.X_MEM = true;
                m.routeOffline(la1, lo1, la2, lo2, false, false, why);
                System.out.println("EST " + c[0] + "/" + c[1] + "/" + c[3] + " " + Math.round(Trips.dist(la1, lo1, la2, lo2) / 1000) + "km" + (rev == 0 ? ">" : "<") + " "
                    + (r == null ? "NO(" + why[0] + ")" : Math.round(r.totalDistM / 1000) + "km " + Math.round(r.totalDurS / 60) + "min") + " " + ms + "ms nodos,bloques,exp,MB: " + OfflineMap.X_OUT);
            }
        }
    }
}
