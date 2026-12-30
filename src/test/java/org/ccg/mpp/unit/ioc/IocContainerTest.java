package org.ccg.mpp.unit.ioc;

import static org.junit.jupiter.api.Assertions.*;

import org.ccg.mpp.ex.DependencyInjectionException;
import org.ccg.mpp.ioc.IocContainer;
import org.junit.jupiter.api.Test;

public class IocContainerTest {
    @Test
    public void get_unregistered_class_returns_singleton() {
        String firstInstance = IocContainer.get(String.class);
        String secondInstance = IocContainer.get(String.class);

        assertNotNull(firstInstance);
        assertSame(firstInstance, secondInstance);
    }

    @Test
    public void get_class_without_default_constructor_throws_exception() {
        assertThrows(DependencyInjectionException.class, () -> IocContainer.get(Integer.class));
    }
}
