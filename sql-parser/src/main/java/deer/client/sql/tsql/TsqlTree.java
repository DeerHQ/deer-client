package deer.client.sql.tsql;

import java.util.List;

/** L'albero di uno script e gli errori certi trovati leggendolo. */
public record TsqlTree(TsqlNode root, List<TsqlSyntaxError> errors) {}
