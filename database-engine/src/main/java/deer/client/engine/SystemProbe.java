package deer.client.engine;

/**
 * Le letture di sistema su un server Linux: comandi fissi, di sola lettura, mai
 * composti con testo dell'utente.
 */
public enum SystemProbe {
    CPU("uptime; vmstat 1 3"),
    MEMORY("free -m"),
    DISKS("df -hP"),
    NETWORK("cat /proc/net/dev"),
    PROCESSES("ps -eo pid,ppid,user,pcpu,pmem,etime,args --sort=-pcpu | head -n 60"),
    SYSLOG("tail -n 1000 /var/log/syslog", "cat /var/log/syslog"),
    MESSAGES("tail -n 1000 /var/log/messages", "cat /var/log/messages"),
    KERNEL("dmesg | tail -n 500"),
    CRONTAB("crontab -l"),
    FSTAB("cat /etc/fstab"),
    HOSTS("cat /etc/hosts"),
    SYSCTL("cat /etc/sysctl.conf"),
    LIMITS("cat /etc/security/limits.conf"),
    ORATAB("cat /etc/oratab"),
    MYSQL_CONFIG("cat /etc/my.cnf"),
    MSSQL_CONFIG("cat /var/opt/mssql/mssql.conf"),
    SAMPLE("vmstat 1 2; free -m; cat /proc/net/dev; df -hP");

    /** L'unico comando che scrive: il testo arriva dallo standard input, mai nella riga di comando. */
    public static final String WRITE_CRONTAB = "crontab -";

    private final String command;

    private final String whole;

    SystemProbe(String command) {
        this(command, null);
    }

    SystemProbe(String command, String whole) {
        this.command = command;
        this.whole = whole;
    }

    /** Il comando che legge tutto un registro per cercarvi; {@code null} se non è un registro. */
    public String whole() {
        return whole;
    }

    /** Il comando, da mostrare all'utente. */
    public String command() {
        return command;
    }

    /** L'esito: codice di uscita, uscita e errori del comando. */
    public record Reading(int exit, String output, String error) {}
}
