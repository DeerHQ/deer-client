/**
 * Il consigliere delle query: il piano di esecuzione in una forma che non
 * dipende dal motore ({@link deer.client.db.advisor.PlanStep}), i problemi
 * che vi si leggono e gli indici proposti
 * ({@link deer.client.db.advisor.QueryAdvisor}). Il piano lo legge il plugin
 * ({@link deer.client.db.advisor.QueryPlans}); qui non si nomina un motore e
 * non si esegue nulla.
 */
package deer.client.db.advisor;
