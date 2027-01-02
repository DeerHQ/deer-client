package deer.client.db.admin;

/** Ciò che si crea o si toglie oltre ad accessi e ruoli del database. */
public enum PrincipalAction {
    USER_WITHOUT_LOGIN, SERVER_ROLE_CREATE, SERVER_ROLE_ADD, SERVER_ROLE_REMOVE, SERVER_ROLE_DROP, APP_ROLE_CREATE,
    APP_ROLE_DROP
}
