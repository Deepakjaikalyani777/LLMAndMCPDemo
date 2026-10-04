package com.example.medibook.server

import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.atomic.AtomicInteger

/**
 * The "real world" behind the MCP server: doctors, their working hours and booked appointments.
 * In production this would be a database or a hospital's scheduling API. Here it's in memory.
 */
class ClinicRepository {

    data class Doctor(
        val id: String,
        val name: String,
        val specialty: String,
        val area: String,
        val clinic: String,
        val feeInr: Int,
        val rating: Double,
        val workingDays: Set<java.time.DayOfWeek>,
        val slots: List<LocalTime>,
    )

    data class Appointment(
        val id: String,
        val doctorId: String,
        val date: LocalDate,
        val time: LocalTime,
        val patientName: String,
        val reason: String,
    )

    private val weekdays = java.time.DayOfWeek.entries.toSet() - java.time.DayOfWeek.SUNDAY
    private val morning = listOf("09:30", "10:30", "11:30").map(LocalTime::parse)
    private val evening = listOf("17:00", "18:00", "19:00").map(LocalTime::parse)

    val doctors = listOf(
        Doctor("D1", "Dr. Asha Rao", "Dermatologist", "Andheri", "SkinFirst Clinic", 800, 4.8, weekdays, morning + evening),
        Doctor("D2", "Dr. Vikram Mehta", "Dermatologist", "Bandra", "Glow Skin Centre", 1200, 4.6, weekdays, evening),
        Doctor("D3", "Dr. Neha Kulkarni", "General Physician", "Andheri", "CarePlus Clinic", 500, 4.7, weekdays + java.time.DayOfWeek.SUNDAY, morning + evening),
        Doctor("D4", "Dr. Arjun Iyer", "Cardiologist", "Powai", "HeartWell Hospital", 1500, 4.9, weekdays, morning),
        Doctor("D5", "Dr. Farah Khan", "Pediatrician", "Bandra", "Little Steps Clinic", 900, 4.8, weekdays, morning + evening),
        Doctor("D6", "Dr. Rohan Desai", "Dentist", "Powai", "SmileCraft Dental", 700, 4.5, weekdays, morning + evening),
        Doctor("D7", "Dr. Meera Joshi", "ENT Specialist", "Andheri", "ClearSound ENT", 1000, 4.7, weekdays, evening),
    )

    private val appointments = mutableListOf<Appointment>()
    private val nextId = AtomicInteger(1001)

    init {
        // Pre-book a couple of slots so "that slot is taken" can actually happen in a demo.
        val tomorrow = LocalDate.now().plusDays(1)
        appointments += Appointment("A0999", "D1", tomorrow, LocalTime.parse("18:00"), "Someone Else", "Follow-up")
        appointments += Appointment("A0998", "D1", tomorrow, LocalTime.parse("17:00"), "Someone Else", "Acne")
    }

    fun findDoctor(id: String) = doctors.firstOrNull { it.id.equals(id, ignoreCase = true) }

    fun search(specialty: String?, area: String?) = doctors.filter { d ->
        (specialty.isNullOrBlank() || d.specialty.contains(specialty, ignoreCase = true) ||
            specialty.contains(d.specialty, ignoreCase = true)) &&
            (area.isNullOrBlank() || d.area.equals(area, ignoreCase = true))
    }

    @Synchronized
    fun freeSlots(doctor: Doctor, date: LocalDate): List<LocalTime> {
        if (date.dayOfWeek !in doctor.workingDays) return emptyList()
        val taken = appointments.filter { it.doctorId == doctor.id && it.date == date }.map { it.time }.toSet()
        return doctor.slots.filter { it !in taken }
    }

    @Synchronized
    fun book(doctor: Doctor, date: LocalDate, time: LocalTime, patient: String, reason: String): Appointment {
        require(!date.isBefore(LocalDate.now())) { "Cannot book in the past ($date)." }
        require(time in freeSlots(doctor, date)) {
            "Slot $time on $date is not available for ${doctor.name}. Free slots: ${freeSlots(doctor, date).joinToString()}"
        }
        return Appointment("A${nextId.getAndIncrement()}", doctor.id, date, time, patient, reason)
            .also { appointments += it }
    }

    @Synchronized
    fun appointmentsOf(patient: String) =
        appointments.filter { it.patientName.equals(patient, ignoreCase = true) }.sortedWith(compareBy({ it.date }, { it.time }))

    @Synchronized
    fun cancel(appointmentId: String): Appointment? =
        appointments.firstOrNull { it.id.equals(appointmentId, ignoreCase = true) }?.also { appointments.remove(it) }
}
