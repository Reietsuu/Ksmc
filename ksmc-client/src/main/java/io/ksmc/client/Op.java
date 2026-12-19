package io.ksmc.client;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Opération de {@code api/rest-v1.txt} appelée par la méthode (vérifié par le test de couverture). */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@interface Op {
    String[] value();
}
