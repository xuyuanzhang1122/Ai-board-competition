package com.ym.ai_story_studio_server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Component;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SpringComponentConstructorTest {

    @Test
    void multiConstructorSpringComponentsMustMarkExactlyOneAutowiredConstructor() throws ClassNotFoundException {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class));

        var candidates = scanner.findCandidateComponents("com.ym.ai_story_studio_server");
        assertThat(candidates).isNotEmpty();

        List<String> violations = new ArrayList<>();
        for (BeanDefinition candidate : candidates) {
            Class<?> type = Class.forName(candidate.getBeanClassName());
            Constructor<?>[] constructors = type.getDeclaredConstructors();
            if (constructors.length <= 1) {
                continue;
            }
            long autowiredCount = Arrays.stream(constructors)
                    .filter(c -> c.isAnnotationPresent(Autowired.class))
                    .count();
            if (autowiredCount != 1) {
                violations.add(type.getName() + " has " + constructors.length
                        + " constructors and " + autowiredCount + " @Autowired constructors");
            }
        }

        assertThat(violations)
                .as("Spring components with multiple constructors must annotate exactly one constructor with @Autowired")
                .isEmpty();
    }
}
