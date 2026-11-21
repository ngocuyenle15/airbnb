package com.userservice.entity;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/** U4: @Data on bidirectional entities recursed forever in toString/hashCode. */
class EntityToStringRecursionTest {

    private static User linkedGraph() {
        User user = new User();
        user.setKeycloakUserId("kc-1");
        user.setFirstName("A");
        user.setLastName("B");

        UserAddress address = new UserAddress();
        address.setUser(user);
        address.setCity("Hanoi");
        user.setAddresses(new ArrayList<>(List.of(address)));

        HostProfile hostProfile = new HostProfile();
        hostProfile.setUser(user);
        user.setHostProfile(hostProfile);

        UserPreference preference = new UserPreference();
        preference.setUser(user);
        user.setPreferences(preference);
        return user;
    }

    @Test
    void toStringAndHashCodeTerminateOnLinkedGraph() {
        User user = linkedGraph();
        EmergencyContact contact = new EmergencyContact();
        contact.setUser(user);
        List<Object> nodes = List.of(user, user.getAddresses().getFirst(), user.getHostProfile(),
                user.getPreferences(), contact);

        for (Object node : nodes) {
            assertThatCode(node::toString).as(node.getClass().getSimpleName() + ".toString").doesNotThrowAnyException();
            assertThatCode(node::hashCode).as(node.getClass().getSimpleName() + ".hashCode").doesNotThrowAnyException();
        }
        assertThat(user.toString()).contains("kc-1").doesNotContain("Hanoi");
        assertThat(user.getAddresses().getFirst().toString()).doesNotContain("kc-1");
    }

    @Test
    void entityStaysFindableInHashSetAfterMutation() {
        User user = linkedGraph();
        Set<User> set = new HashSet<>();
        set.add(user);
        user.setFirstName("Changed");
        assertThat(set.contains(user)).as("HashSet lookup uses hashCode").isTrue();
    }
}
