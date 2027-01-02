package deer.client.driver.sqlserver;

/** Le query che ricompongono il comando di creazione degli oggetti senza un testo nel catalogo. */
final class SqlServerDefinitions {
    private SqlServerDefinitions() {}

    static final String PARTITION_FUNCTION = "SELECT 'CREATE PARTITION FUNCTION ' + QUOTENAME(f.name) + ' (' "
            + "+ TYPE_NAME(p.system_type_id) + CASE WHEN TYPE_NAME(p.system_type_id) IN ('varchar', 'char', "
            + "'varbinary', 'binary') THEN '(' + CAST(p.max_length AS varchar(10)) + ')' WHEN "
            + "TYPE_NAME(p.system_type_id) IN ('nvarchar', 'nchar') THEN '(' + CAST(p.max_length / 2 AS "
            + "varchar(10)) + ')' WHEN TYPE_NAME(p.system_type_id) IN ('decimal', 'numeric') THEN '(' + "
            + "CAST(p.precision AS varchar(3)) + ', ' + CAST(p.scale AS varchar(3)) + ')' ELSE '' END "
            + "+ ') AS RANGE ' + CASE WHEN f.boundary_value_on_right = 1 THEN 'RIGHT' ELSE 'LEFT' END "
            + "+ ' FOR VALUES (' + ISNULL(STUFF((SELECT ', ' + CASE WHEN SQL_VARIANT_PROPERTY(r.value, "
            + "'BaseType') IN ('int', 'bigint', 'smallint', 'tinyint', 'decimal', 'numeric', 'bit') "
            + "THEN CONVERT(nvarchar(100), r.value) ELSE 'N''' + REPLACE(CONVERT(nvarchar(100), r.value, 126), "
            + "'''', '''''') + '''' END FROM sys.partition_range_values r WHERE r.function_id = f.function_id "
            + "ORDER BY r.boundary_id FOR XML PATH(''), TYPE).value('.', 'nvarchar(max)'), 1, 2, ''), '') + ');' "
            + "FROM sys.partition_functions f JOIN sys.partition_parameters p ON p.function_id = f.function_id "
            + "WHERE f.name = ?";

    static final String PARTITION_SCHEME = "SELECT 'CREATE PARTITION SCHEME ' + QUOTENAME(s.name) "
            + "+ ' AS PARTITION ' + QUOTENAME(f.name) + ' TO (' + STUFF((SELECT ', ' + QUOTENAME(g.name) "
            + "FROM sys.destination_data_spaces d JOIN sys.filegroups g ON g.data_space_id = d.data_space_id "
            + "WHERE d.partition_scheme_id = s.data_space_id ORDER BY d.destination_id FOR XML PATH(''), TYPE)"
            + ".value('.', 'nvarchar(max)'), 1, 2, '') + ');' FROM sys.partition_schemes s "
            + "JOIN sys.partition_functions f ON f.function_id = s.function_id WHERE s.name = ?";

    /** Senza accessi né password: quelli si associano a parte. */
    static final String LINKED_SERVER = "SELECT 'EXEC master.dbo.sp_addlinkedserver @server = N''' "
            + "+ REPLACE(name, '''', '''''') + '''' + CASE WHEN product = 'SQL Server' THEN ', @srvproduct = "
            + "N''SQL Server''' ELSE ', @srvproduct = N''' + REPLACE(product, '''', '''''') + ''', @provider = N''' "
            + "+ REPLACE(provider, '''', '''''') + ''', @datasrc = N''' + REPLACE(ISNULL(data_source, ''), '''', "
            + "'''''') + '''' END + ';' FROM sys.servers WHERE is_linked = 1 AND name = ?";

    static final String ASSEMBLY = "SELECT 'CREATE ASSEMBLY ' + QUOTENAME(a.name) + ' FROM ' "
            + "+ CONVERT(varchar(max), f.content, 1) + ' WITH PERMISSION_SET = ' + CASE a.permission_set "
            + "WHEN 2 THEN 'EXTERNAL_ACCESS' WHEN 3 THEN 'UNSAFE' ELSE 'SAFE' END + ';' FROM sys.assemblies a "
            + "JOIN sys.assembly_files f ON f.assembly_id = a.assembly_id AND f.file_id = 1 WHERE a.name = ?";

    static final String TABLE_TYPE = "SELECT 'CREATE TYPE ' + QUOTENAME(SCHEMA_NAME(t.schema_id)) + '.' "
            + "+ QUOTENAME(t.name) + ' AS TABLE (' + STUFF((SELECT ', ' + QUOTENAME(c.name) + ' ' "
            + "+ TYPE_NAME(c.user_type_id) + CASE WHEN TYPE_NAME(c.user_type_id) IN ('varchar', 'char', "
            + "'varbinary', 'binary', 'nvarchar', 'nchar') THEN '(' + CASE WHEN c.max_length = -1 THEN 'max' "
            + "ELSE CAST(CASE WHEN TYPE_NAME(c.user_type_id) IN ('nvarchar', 'nchar') THEN c.max_length / 2 "
            + "ELSE c.max_length END AS varchar(10)) END + ')' WHEN TYPE_NAME(c.user_type_id) IN ('decimal', "
            + "'numeric') THEN '(' + CAST(c.precision AS varchar(3)) + ', ' + CAST(c.scale AS varchar(3)) + ')' "
            + "ELSE '' END + CASE WHEN c.is_nullable = 1 THEN ' NULL' ELSE ' NOT NULL' END FROM sys.columns c "
            + "WHERE c.object_id = t.type_table_object_id ORDER BY c.column_id FOR XML PATH(''), TYPE)"
            + ".value('.', 'nvarchar(max)'), 1, 2, '') + ');' FROM sys.table_types t "
            + "WHERE t.name = ? AND SCHEMA_NAME(t.schema_id) = ?";
}
