package com.example.medibook.server

import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.LocalTime

/**
 * The TOOLS this MCP server exposes.
 *
 * Each tool = name + human description + JSON Schema for its input.
 * The description is written FOR THE LLM: it is the only thing the model reads to decide
 * whether and how to call the tool. Good descriptions = good tool use.
 */
class ClinicTools(private val repo: ClinicRepository) {

    data class Outcome(val text: String, val isError: Boolean = false)

    private class ToolDef(
        val name: String,
        val title: String,
        val description: String,
        val schema: JsonObject,
        val run: (JsonObject) -> Outcome,
    )

    private val tools = listOf(
        ToolDef(
            name = "search_doctors",
            title = "Search doctors",
            description = "Find doctors at MediBook partner clinics by medical specialty and/or area of the city. " +
                "Known specialties: Dermatologist, General Physician, Cardiologist, Pediatrician, Dentist, ENT Specialist. " +
                "Known areas: Andheri, Bandra, Powai. Returns doctor id, name, clinic, fee and rating.",
            schema = schema(
                "specialty" to prop("string", "Medical specialty, e.g. Dermatologist"),
                "area" to prop("string", "City area, e.g. Andheri"),
            ),
            run = ::searchDoctors,
        ),
        ToolDef(
            name = "get_available_slots",
            title = "Get free slots",
            description = "List the free appointment times for one doctor on one date. Call this before booking.",
            schema = schema(
                "doctor_id" to prop("string", "Doctor id from search_doctors, e.g. D1"),
                "date" to prop("string", "Date in ISO format YYYY-MM-DD"),
                required = listOf("doctor_id", "date"),
            ),
            run = ::availableSlots,
        ),
        ToolDef(
            name = "book_appointment",
            title = "Book appointment",
            description = "Book an appointment. Only call this after the user has confirmed the doctor, date and time. " +
                "Fails if the slot is not free.",
            schema = schema(
                "doctor_id" to prop("string", "Doctor id, e.g. D1"),
                "date" to prop("string", "Date in ISO format YYYY-MM-DD"),
                "time" to prop("string", "Start time HH:mm (24h), must be one of the free slots"),
                "patient_name" to prop("string", "Full name of the patient"),
                "reason" to prop("string", "Short reason for the visit"),
                required = listOf("doctor_id", "date", "time", "patient_name"),
            ),
            run = ::book,
        ),
        ToolDef(
            name = "list_my_appointments",
            title = "My appointments",
            description = "List upcoming appointments for a patient by name.",
            schema = schema("patient_name" to prop("string", "Full name of the patient"), required = listOf("patient_name")),
            run = ::listAppointments,
        ),
        ToolDef(
            name = "cancel_appointment",
            title = "Cancel appointment",
            description = "Cancel an existing appointment by its id (e.g. A1001). Confirm with the user before cancelling.",
            schema = schema("appointment_id" to prop("string", "Appointment id, e.g. A1001"), required = listOf("appointment_id")),
            run = ::cancel,
        ),
    ).associateBy { it.name }

    fun has(name: String) = name in tools

    /** Result of tools/list: what the client will forward to the LLM. */
    fun definitions(): JsonArray = buildJsonArray {
        tools.values.forEach { t ->
            addJsonObject {
                put("name", t.name)
                put("title", t.title)
                put("description", t.description)
                put("inputSchema", t.schema)
            }
        }
    }

    fun call(name: String, args: JsonObject): Outcome = try {
        tools.getValue(name).run(args)
    } catch (e: IllegalArgumentException) {
        Outcome("Error: ${e.message}", isError = true)
    } catch (e: java.time.format.DateTimeParseException) {
        Outcome("Error: could not parse '${e.parsedString}'. Use YYYY-MM-DD for dates and HH:mm for times.", isError = true)
    }

    // ---- tool implementations -------------------------------------------------------------

    private fun searchDoctors(a: JsonObject): Outcome {
        val found = repo.search(a.str("specialty"), a.str("area"))
        if (found.isEmpty()) return Outcome("No doctors found for that specialty/area.")
        return Outcome(found.joinToString("\n") {
            "${it.id} | ${it.name} | ${it.specialty} | ${it.clinic}, ${it.area} | fee ₹${it.feeInr} | ★${it.rating}"
        })
    }

    private fun availableSlots(a: JsonObject): Outcome {
        val doctor = doctor(a)
        val date = LocalDate.parse(a.req("date"))
        val free = repo.freeSlots(doctor, date)
        return if (free.isEmpty()) Outcome("${doctor.name} has no free slots on $date (${date.dayOfWeek}).")
        else Outcome("${doctor.name} free slots on $date (${date.dayOfWeek}): ${free.joinToString()}")
    }

    private fun book(a: JsonObject): Outcome {
        val doctor = doctor(a)
        val appt = repo.book(
            doctor,
            LocalDate.parse(a.req("date")),
            LocalTime.parse(a.req("time")),
            a.req("patient_name"),
            a.str("reason") ?: "Consultation",
        )
        return Outcome(
            "CONFIRMED ✅ Appointment ${appt.id}: ${appt.patientName} with ${doctor.name} (${doctor.specialty}) " +
                "at ${doctor.clinic}, ${doctor.area} on ${appt.date} at ${appt.time}. Fee ₹${doctor.feeInr}, pay at clinic."
        )
    }

    private fun listAppointments(a: JsonObject): Outcome {
        val list = repo.appointmentsOf(a.req("patient_name"))
        if (list.isEmpty()) return Outcome("No appointments found for ${a.req("patient_name")}.")
        return Outcome(list.joinToString("\n") { ap ->
            val d = repo.findDoctor(ap.doctorId)!!
            "${ap.id} | ${ap.date} ${ap.time} | ${d.name} (${d.specialty}) | ${d.clinic}, ${d.area} | ${ap.reason}"
        })
    }

    private fun cancel(a: JsonObject): Outcome {
        val removed = repo.cancel(a.req("appointment_id"))
            ?: return Outcome("No appointment with id ${a.req("appointment_id")}.", isError = true)
        return Outcome("Cancelled appointment ${removed.id} on ${removed.date} at ${removed.time}.")
    }

    // ---- helpers ------------------------------------------------------------------------------

    private fun doctor(a: JsonObject) =
        repo.findDoctor(a.req("doctor_id")) ?: throw IllegalArgumentException("Unknown doctor_id '${a.req("doctor_id")}'.")

    private fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.req(key: String) = str(key) ?: throw IllegalArgumentException("Missing required argument '$key'.")

    private fun prop(type: String, description: String) = buildJsonObject {
        put("type", type); put("description", description)
    }

    private fun schema(vararg props: Pair<String, JsonObject>, required: List<String> = emptyList()) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, v) -> put(k, v) } }
        putJsonArray("required") { required.forEach { add(it) } }
    }
}
