package deer.client.platform;

/** La barra del titolo che il sistema disegna attorno alle finestre, dove il tema dell'app non arriva. */
public interface TitleBar {
    /**
     * Chiede al sistema la barra scura o chiara. Se non la sa fare, non cambia nulla.
     *
     * @param window l'identificativo che il sistema dà alla finestra
     */
    void setDark(long window, boolean dark);
}
