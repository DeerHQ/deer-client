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
    SYSLOG("tail -n 1000 /var/log/syslog"),
    MESSAGES("tail -n 1000 /var/log/messages"),
    KERNEL("dmesg | tail -n 500"),
    CRONTAB("crontab -l");

    private final String command;

    SystemProbe(String command) {
        this.command = command;
    }

    /** Il comando, da mostrare all'utente. */
    public String command() {
        return command;
    }

    /** L'esito: codice di uscita, uscita e errori del comando. */
    public record Reading(int exit, String output, String error) {}
}
