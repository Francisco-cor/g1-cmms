package com.g1.cmms;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

class ModularArchitectureTest {

    private final ApplicationModules modules = ApplicationModules.of(G1CmmsApplication.class);

    @Test
    void verifiesModularStructureAndNoCycles() {
        modules.verify();
    }

    @Test
    void generatesModuleDocumentation() {
        new Documenter(modules).writeDocumentation();
    }
}
