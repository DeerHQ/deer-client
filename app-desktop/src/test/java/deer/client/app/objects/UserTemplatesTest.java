package deer.client.app.objects;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class UserTemplatesTest {
    @Test
    void ilNomeDiventaSegnapostoSoloSeIntero() {
        assertEquals("CREATE PROCEDURE {{object}} AS new_object_id int; -- {{name}}",
                UserTemplates.generic("CREATE PROCEDURE app.new_object AS new_object_id int; -- NEW_OBJECT",
                        "app.new_object", "new_object"));
    }
}
