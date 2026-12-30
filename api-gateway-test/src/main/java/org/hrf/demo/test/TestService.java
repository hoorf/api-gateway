package org.hrf.demo.test;

import org.hrf.gateway.core.annotation.MappingApi;
import org.springframework.stereotype.Component;

@Component
public class TestService {

    @MappingApi("org.hrf.user")
    public String getUser(String id) {
        return "id:" + id;
    }

    @MappingApi("org.hrf.add")
    public Integer add(Integer a, Integer b) {
        return (a == null ? 0 : a) + (b == null ? 0 : b);
    }
}
