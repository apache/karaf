/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.karaf.itests.validation;

import java.util.List;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.HibernateValidator;

/**
 * Validates a record, the message uses the expression language.
 */
class BookingValidator {

    record Booking(@Size(min = 6, message = "${validatedValue} is shorter than ${min * 1}") String flight) {
    }

    static List<String> validate(String flight) {
        // the provider and the expression language are found with the context class loader
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(HibernateValidator.class.getClassLoader());
        try (ValidatorFactory factory = Validation.byProvider(HibernateValidator.class)
                .providerResolver(() -> List.of(new HibernateValidator()))
                .configure()
                .buildValidatorFactory()) {
            return factory.getValidator().validate(new Booking(flight)).stream()
                    .map(ConstraintViolation::getMessage)
                    .toList();
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
    }

}
