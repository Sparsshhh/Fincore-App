package com.sparsh.fincore;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.util.Map;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** Decision 0060: the search box above the list of payments. */
class SearchIT extends AbstractIntegrationTest {

    private String ann;
    private String ben;

    @BeforeEach
    void somePayments() throws Exception {
        ann = registerAndLogin("ann@example.com", PASSWORD);
        ben = registerAndLogin("ben.rao@example.com", PASSWORD);
        register("cat_1@example.com", PASSWORD);
        fund(ann, "1500.00");
        transfer(ann, "t1", "ben.rao@example.com", "250.00");
        transfer(ann, "t2", "cat_1@example.com", "99.50");
        mvc.perform(post("/api/v1/transfers").header("Authorization", bearer(ann)).header("Idempotency-Key", "t3")
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                        "receiverEmail", "cat_1@example.com", "amount", "10.00", "remarks", "100% Chai"))));
        transfer(ann, "refused", "ben.rao@example.com", "99999.00");
    }

    private void find(String token, String text, String... amounts) throws Exception {
        mvc.perform(get("/api/v1/transactions").param("q", text).header("Authorization", bearer(token)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[*].amount", Matchers.contains(amounts)));
    }

    private void findNothing(String token, String text) throws Exception {
        mvc.perform(get("/api/v1/transactions").param("q", text).header("Authorization", bearer(token)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    void findsThePerson_theNote_andTheAmount() throws Exception {
        find(ann, "BEN", "99999.00", "250.00");
        find(ann, " chai ", "10.00");
        find(ann, "₹1,500", "1500.00");
        find(ann, "99.5", "99.50");
        find(ben, "ann@", "250.00");
    }

    @Test
    void signsOfTheSearchLanguageAreOrdinaryText() throws Exception {
        find(ann, "%", "10.00");
        find(ann, "cat_1", "10.00", "99.50");
        findNothing(ann, "b_n");
        findNothing(ann, "!");
    }

    /** The visibility rule still holds, one's own address is not "the other person", and the system account stays hidden. */
    @Test
    void itShowsNothingMoreThanTheListDoes() throws Exception {
        findNothing(ben, "99999");
        findNothing(ben, "ben");
        findNothing(ben, "chai");
        findNothing(ann, "system@");
    }

    @Test
    void anEmptySearchIsTheWholeList_andAnEndlessOneIsRefused() throws Exception {
        find(ben, "  ", "250.00");
        mvc.perform(get("/api/v1/transactions").param("q", "x".repeat(141)).header("Authorization", bearer(ann)))
                .andExpect(status().isBadRequest());
    }
}
