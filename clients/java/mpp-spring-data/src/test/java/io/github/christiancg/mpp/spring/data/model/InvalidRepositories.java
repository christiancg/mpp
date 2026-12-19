package io.github.christiancg.mpp.spring.data.model;

import io.github.christiancg.mpp.spring.data.repository.MppRepository;
import java.util.List;

@SuppressWarnings("unused")
public interface InvalidRepositories {
    interface NotContainingRepository extends MppRepository<Widget, String> {
        List<Widget> findByNameNotContaining(String text);
    }

    interface TwoOrdersRepository extends MppRepository<Widget, String> {
        List<Widget> findByNameOrderBySizeAscNameDesc(String name);
    }

    interface IdIgnoreCaseRepository extends MppRepository<Widget, String> {
        List<Widget> findByCodeIgnoreCase(String code);
    }

    interface IdStartingWithIgnoreCaseRepository extends MppRepository<Widget, String> {
        List<Widget> findByCodeStartingWithIgnoreCase(String prefix);
    }

    interface TransientRepository extends MppRepository<Widget, String> {
        List<Widget> findByScratch(String value);
    }

    interface NumericIdRepository extends MppRepository<Widget, Long> {
    }
}
