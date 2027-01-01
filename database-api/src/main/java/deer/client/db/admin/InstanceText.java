package deer.client.db.admin;

import deer.client.core.Explanation;

/** Gli avvisi sull'istanza che più motori condividono. */
public enum InstanceText implements Explanation.Code {
    RECOVERY_NEARLY_FULL("L'area {0} è occupata al {1}% (spazio recuperabile escluso): quando è piena il database "
            + "si ferma. Salva e cancella i log archiviati, o allarga l'area."),
    RECOVERY_HOURS_LEFT("Al ritmo delle ultime 24 ore l'area {0} si riempie tra circa {1} ore."),
    REPLICA_NOT_HEALTHY("La replica {0} non è sana: {1}");

    private final String italian;

    InstanceText(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "instance";
    }
}
