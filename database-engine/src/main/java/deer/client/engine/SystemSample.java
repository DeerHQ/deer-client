package deer.client.engine;

/** I numeri di una lettura {@link SystemProbe#SAMPLE}; -1 se il comando non li ha dati. */
public record SystemSample(double cpu, double memory, double swap, double disk, long received, long sent) {

    public static SystemSample parse(String output) {
        double cpu = -1;
        double memory = -1;
        double swap = -1;
        double disk = -1;
        long received = -1;
        long sent = -1;
        int idle = -1;
        for (String raw : output.split("\n")) {
            String[] f = raw.strip().split("\\s+");
            if (f.length > 0 && java.util.Arrays.asList(f).contains("id") && raw.contains(" us ")) {
                idle = java.util.Arrays.asList(f).indexOf("id");
            } else if (idle >= 0 && f.length > idle && f[0].matches("\\d+")) {
                cpu = 100 - Double.parseDouble(f[idle]);
            } else if (f.length > 2 && (f[0].equals("Mem:") || f[0].equals("Swap:"))) {
                double total = Double.parseDouble(f[1]);
                double used = total == 0 ? 0 : Double.parseDouble(f[2]) * 100 / total;
                if (f[0].equals("Mem:")) {
                    memory = used;
                } else {
                    swap = used;
                }
            } else if (raw.contains(":") && !f[0].startsWith("lo:")) {
                String[] n = raw.substring(raw.indexOf(':') + 1).strip().split("\\s+");
                if (n.length >= 16 && n[0].matches("\\d+")) {
                    received = Math.max(0, received) + Long.parseLong(n[0]);
                    sent = Math.max(0, sent) + Long.parseLong(n[8]);
                }
            } else if (f.length >= 6 && f[4].matches("\\d+%")) {
                disk = Math.max(disk, Double.parseDouble(f[4].substring(0, f[4].length() - 1)));
            }
        }
        return new SystemSample(cpu, memory, swap, disk, received, sent);
    }
}
