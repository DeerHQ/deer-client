package deer.client.driver.sqlserver;

import deer.client.core.ConnectionProfile;
import deer.client.db.ProjectPackages;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * SqlPackage e {@code dotnet build}. SqlPackage riceve una password solo negli
 * argomenti o in un file: perciò si usa solo con l'autenticazione integrata di
 * Windows o con quella interattiva di Microsoft Entra, che non ne hanno.
 */
final class SqlServerPackages implements ProjectPackages {
    private final boolean windows;

    SqlServerPackages() {
        this(System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("win"));
    }

    SqlServerPackages(boolean windows) {
        this.windows = windows;
    }

    @Override
    public String packageProgram() {
        return "sqlpackage";
    }

    @Override
    public String buildProgram() {
        return "dotnet";
    }

    @Override
    public List<String> buildArguments(Path project) {
        return List.of("build", project.toAbsolutePath().toString(), "-nologo");
    }

    @Override
    public List<String> packageExtensions() {
        return List.of("dacpac", "bacpac");
    }

    @Override
    public Optional<List<String>> connectionArguments(ConnectionProfile profile, boolean source, String database) {
        if (!profile.customUrl().isEmpty()) {
            return Optional.empty();
        }
        boolean integrated = windows && "true".equalsIgnoreCase(property(profile, "integratedSecurity"));
        boolean interactive = "ActiveDirectoryInteractive".equalsIgnoreCase(property(profile, "authentication"));
        if (!integrated && !interactive) {
            return Optional.empty();
        }
        String side = source ? "/Source" : "/Target";
        List<String> out = new ArrayList<>();
        String host = profile.host().isEmpty() ? "localhost" : profile.host();
        out.add(side + "ServerName:" + host + "," + (profile.port() > 0 ? profile.port() : 1433));
        out.add(side + "DatabaseName:" + database);
        if ("true".equalsIgnoreCase(property(profile, "trustServerCertificate"))) {
            out.add(side + "TrustServerCertificate:True");
        }
        String encrypt = property(profile, "encrypt");
        if ("false".equalsIgnoreCase(encrypt)) {
            out.add(side + "EncryptConnection:False");
        }
        if (interactive) {
            out.add("/UniversalAuthentication:True");
        }
        return Optional.of(out);
    }

    private static String property(ConnectionProfile profile, String name) {
        return profile.properties().entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue).findFirst().orElse("");
    }

    @Override
    public List<String> fileTarget(Path file, String database) {
        return List.of("/TargetFile:" + file.toAbsolutePath(), "/TargetDatabaseName:" + database);
    }

    @Override
    public List<String> arguments(Request r) {
        List<String> out = new ArrayList<>();
        out.add("/Action:" + switch (r.action()) {
            case EXTRACT -> "Extract";
            case EXPORT -> "Export";
            case IMPORT -> "Import";
            case SCRIPT -> "Script";
            case REPORT -> "DeployReport";
            case PUBLISH -> "Publish";
        });
        boolean writes = r.action() == Action.EXTRACT || r.action() == Action.EXPORT;
        out.add((writes ? "/TargetFile:" : "/SourceFile:") + r.file().toAbsolutePath());
        out.addAll(r.connection());
        if (r.output() != null) {
            out.add("/OutputPath:" + r.output().toAbsolutePath());
        }
        if (r.action() == Action.SCRIPT || r.action() == Action.REPORT || r.action() == Action.PUBLISH) {
            if (r.profile() != null) {
                out.add("/Profile:" + r.profile().toAbsolutePath());
            }
            r.variables().forEach((name, value) -> out.add("/v:" + name + "=" + value));
            // Esplicito: un profilo non può spegnere il blocco al posto dell'utente.
            out.add("/p:BlockOnPossibleDataLoss=" + (r.allowDataLoss() ? "False" : "True"));
        }
        return out;
    }

    @Override
    public String projectFile() {
        return """
                <?xml version="1.0" encoding="utf-8"?>
                <Project DefaultTargets="Build">
                  <Sdk Name="Microsoft.Build.Sql" Version="1.0.0" />
                  <PropertyGroup>
                    <DSP>Microsoft.Data.Tools.Schema.Sql.Sql160DatabaseSchemaProvider</DSP>
                  </PropertyGroup>
                </Project>
                """;
    }
}
