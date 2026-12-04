package com.userservice.entity;

import org.junit.jupiter.api.Test;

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

        HostProfile hostProfile = new HostProfile();
        hostProfile.setUser(user);
        user.setHostProfile(hostProfile);
        return user;
    }

    @Test
    void toStringAndHashCodeTerminateOnLinkedGraph() {
        User user = linkedGraph();
        List<Object> nodes = List.of(user, user.getHostProfile());

        for (Object node : nodes) {
            assertThatCode(node::toString).as(node.getClass().getSimpleName() + ".toString").doesNotThrowAnyException();
            assertThatCode(node::hashCode).as(node.getClass().getSimpleName() + ".hashCode").doesNotThrowAnyException();
        }
        assertThat(user.toString()).contains("kc-1");
        assertThat(user.getHostProfile().toString()).doesNotContain("kc-1");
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
