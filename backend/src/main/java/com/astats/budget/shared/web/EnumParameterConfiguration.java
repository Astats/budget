package com.astats.budget.shared.web;

import com.astats.api.config.EnumConverterConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** Reads enums in query parameters by their contract value; Spring alone expects the Java name. */
@Configuration(proxyBeanMethods = false)
@Import(EnumConverterConfiguration.class)
class EnumParameterConfiguration {}
