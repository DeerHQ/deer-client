package deer.client.driver.sqlserver;

import deer.client.db.cloud.ServiceApi;
import deer.client.db.cloud.ServiceApi.Parent;
import deer.client.db.cloud.ServiceApi.Section;
import java.util.List;

/** Le risorse del servizio di gestione dei database T-SQL nel cloud, secondo la sua interfaccia REST. */
final class SqlServerCloudApi {

    private static final String VERSION = "2021-11-01";

    static final ServiceApi API = new ServiceApi("https://management.azure.com",
            "https://management.azure.com/.default", "/subscriptions?api-version=2020-01-01",
            "/providers/Microsoft.Sql/servers?api-version=" + VERSION, List.of(
                    new Section("elasticPools", Parent.SERVER, "/elasticPools", VERSION, """
                            {
                              "location": "westeurope",
                              "sku": { "name": "StandardPool", "tier": "Standard", "capacity": 50 }
                            }""", true, false),
                    new Section("failoverGroups", Parent.SERVER, "/failoverGroups", VERSION, """
                            {
                              "properties": {
                                "readWriteEndpoint": { "failoverPolicy": "Manual" },
                                "partnerServers": [ { "id": "" } ],
                                "databases": []
                              }
                            }""", true, true),
                    new Section("firewallRules", Parent.SERVER, "/firewallRules", VERSION, """
                            {
                              "properties": { "startIpAddress": "", "endIpAddress": "" }
                            }""", false, false),
                    new Section("managedInstances", Parent.SUBSCRIPTION,
                            "/providers/Microsoft.Sql/managedInstances", VERSION, "", false, false),
                    new Section("instanceLinks", Parent.INSTANCE, "/distributedAvailabilityGroups",
                            "2021-11-01-preview", """
                            {
                              "properties": {
                                "primaryAvailabilityGroupName": "",
                                "secondaryAvailabilityGroupName": "",
                                "sourceEndpoint": "TCP://server:5022",
                                "targetDatabase": ""
                              }
                            }""", true, false)));

    private SqlServerCloudApi() {
    }
}
