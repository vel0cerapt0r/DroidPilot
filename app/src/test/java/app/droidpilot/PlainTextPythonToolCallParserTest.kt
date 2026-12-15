package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlainTextPythonToolCallParserTest {
    @Test
    fun convertsExactPythonToolMarkupIntoStructuredCall() {
        val code = """#!/usr/bin/env python3
name = input("Введите ваше имя: ")
print(f"Добро пожаловать, {name}!")
"""
        val response = "<tool_call>python.execute<arg_key>code</arg_key><arg_value>$code</arg_value></tool_call>"

        val call = PlainTextPythonToolCallParser.parse(response)

        assertEquals(SandboxMcpTools.TOOL_NAME, call?.name)
        assertEquals(code, com.google.gson.JsonParser.parseString(call!!.arguments).asJsonObject.get("code").asString)
    }

    @Test
    fun rejectsProseUnknownToolsAndUnsupportedArguments() {
        assertNull(PlainTextPythonToolCallParser.parse("Вот вызов: <tool_call>python.execute<arg_key>code</arg_key><arg_value>print(1)</arg_value></tool_call>"))
        assertNull(PlainTextPythonToolCallParser.parse("<tool_call>shell.execute<arg_key>code</arg_key><arg_value>echo hi</arg_value></tool_call>"))
        assertNull(PlainTextPythonToolCallParser.parse("<tool_call>python.execute<arg_key>script</arg_key><arg_value>print(1)</arg_value></tool_call>"))
        assertNull(PlainTextPythonToolCallParser.parse("<tool_call>python.execute<arg_key>code</arg_key><arg_value>   </arg_value></tool_call>"))
        assertNull(PlainTextPythonToolCallParser.parse("<tool_call>python.execute<arg_key>code</arg_key><arg_value>print(1)</arg_value>"))
    }
}
