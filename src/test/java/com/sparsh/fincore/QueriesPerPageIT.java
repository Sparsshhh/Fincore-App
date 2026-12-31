package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** No list asks the database once per row (the "N+1" mistake, decision 0053): a long page costs what a short one does. */
class QueriesPerPageIT extends AbstractIntegrationTest {

    private static final int FRIENDS = 6;

    @Autowired
    private EntityManagerFactory entityManagers;

    private long statementsFor(String path, String token, int size, int rows) throws Exception {
        Statistics statistics = entityManagers.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            statistics.clear();
            mvc.perform(get(path).param("size", "" + size).header("Authorization", bearer(token)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(rows));
            return statistics.getPrepareStatementCount();
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    @Test
    void everyList_usesTheSameNumberOfQueries_howeverManyRowsItShows() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        fund(ann, "100.00");
        for (int i = 0; i < FRIENDS; i++) {   // a different person in every row, so nothing is answered from a copy
            register("friend" + i + "@example.com", PASSWORD);
            transfer(ann, "t" + i, "friend" + i + "@example.com", "1.00").andExpect(status().isOk());
        }
        makeAdmin("ann@example.com");
        ann = accessToken(login("ann@example.com", PASSWORD));

        for (String path : new String[]{"/api/v1/transactions", "/api/v1/wallet/statement", "/api/v1/admin/users",
                "/api/v1/admin/transactions", "/api/v1/admin/audit-logs"}) {
            long one = statementsFor(path, ann, 1, 1);
            assertThat(one).as(path).isPositive();
            assertThat(statementsFor(path, ann, FRIENDS, FRIENDS)).as(path).isEqualTo(one);
        }
    }
}
