package app.droidpilot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PythonExecutionIntentTest {
    @Test
    fun recognizesExplicitCodeCreationAndExecutionRequests() {
        assertTrue(PythonExecutionIntent.requiresExecution("Создай код с приветственным сообщением, проверь его и выведи на экран"))
        assertTrue(PythonExecutionIntent.requiresExecution("Напиши Python-скрипт и запусти его"))
        assertTrue(PythonExecutionIntent.requiresExecution("Вычисли среднее значение списка чисел с помощью Python"))
    }

    @Test
    fun doesNotForcePythonForOrdinaryConversation() {
        assertFalse(PythonExecutionIntent.requiresExecution("Привет! Как дела?"))
        assertFalse(PythonExecutionIntent.requiresExecution("Объясни, что такое цикл for в Python"))
        assertFalse(PythonExecutionIntent.requiresExecution("Покажи пример кода, но не запускай его"))
    }
}
