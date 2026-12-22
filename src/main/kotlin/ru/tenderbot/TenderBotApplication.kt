package ru.tenderbot

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication

@SpringBootApplication
@ConfigurationPropertiesScan
class TenderBotApplication

fun main(args: Array<String>) {
    runApplication<TenderBotApplication>(*args)
}
