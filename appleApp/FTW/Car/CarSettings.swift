import FTWKit
import SwiftUI

/// The owner's cars, in Settings: each with its level, into its own page;
/// and a way to add one. The box keeps the list; each change is one
/// command, and the list is read again after it.
struct CarsSettingsView: View {
    let cars: CarsModel
    @State private var adding = false

    var body: some View {
        List {
            Section {
                ForEach(cars.ordered) { car in
                    PageLink { CarSettingsView(cars: cars, id: car.id) } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(car.shownName).foregroundStyle(Theme.ink)
                            Text(line(car))
                                .font(.footnote)
                                .foregroundStyle(Theme.ink2)
                                .lineLimit(2)
                        }
                    }
                    .accessibilityIdentifier("settings.car.\(car.id)")
                }
                if cars.cars.isEmpty {
                    Text(C("No car yet"))
                        .foregroundStyle(Theme.ink2)
                }
            } footer: {
                Text(cars.canEdit ? C("The cars FTW plans for. Each keeps its own level, goal and sources.") : C("Only the home's owner can change the cars."))
            }
            if cars.canEdit {
                Section {
                    Button { adding = true } label: {
                        Label(C("Add a car"), systemImage: "plus")
                    }
                    .accessibilityIdentifier("settings.cars.add")
                    if let edit = cars.edit[CarsModel.newCarKey] {
                        Text(CarsModel.editText(edit))
                            .font(.footnote)
                            .foregroundStyle(edit.isFailure ? Theme.alarm : Theme.ink2)
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(Theme.ground)
        .navigationTitle(C("Cars"))
        .navigationBarTitleDisplayMode(.inline)
        .animation(Theme.spring, value: cars.cars)
        .refreshable { try? await cars.load() }
        .onAppear { cars.activate() }
        .onDisappear { cars.deactivate() }
        .sheet(isPresented: $adding) { AddCarView(cars: cars) }
    }

    /// "72 % · from the car · 1 h ago · On Easee"
    private func line(_ car: Car) -> String {
        var parts: [String] = []
        if let level = cars.level(car) {
            parts.append(CarText.percent(level) + " · " + CarText.origin(level, nowMs: cars.minuteMs, zone: cars.zone))
        } else {
            parts.append(C("Level unknown"))
        }
        parts.append(cars.charger(of: car).map { CarWords.format("On %@", CarText.chargerName($0)) } ?? C("Not plugged in"))
        return parts.joined(separator: " · ")
    }
}

extension CarsModel.Edit {
    var isFailure: Bool {
        if case .failed = self { return true }
        return false
    }
}

/// One car: its goal, its name, its battery, the sources that report its
/// level, and removing it. The goal opens the same editor as the car view,
/// for a car that is away too. Name, battery and charging power go together
/// with Save; a source goes at once.
struct CarSettingsView: View {
    let cars: CarsModel
    let id: String
    @State private var name = ""
    @State private var kWh: Double = 60
    @State private var charge = CarCharge.unset
    @State private var started = false
    @State private var confirmingRemove = false
    @State private var editingGoal = false
    @Environment(\.dismiss) private var dismiss

    private var car: Car? { cars.car(id) }

    var body: some View {
        Group {
            if let car {
                form(car)
            } else {
                Text(C("FTW no longer has this car."))
                    .foregroundStyle(Theme.ink2)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(Theme.ground)
        .navigationTitle(car?.shownName ?? C("Car"))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            guard !started, let car else { return }
            started = true
            name = car.name
            kWh = car.capacityWh / 1000
            charge = CarCharge(car)
        }
    }

    /// The goal as the car view says it, or that there is none.
    private func goalLine(_ car: Car) -> String {
        guard let goal = car.goal else { return L("No goal yet. Without one, FTW only charges from spare solar.") }
        // Every goal of the week, one a line, where the box keeps them.
        let goals = car.goals.count > 1 ? car.goals : [goal]
        return goals.map { g in
            EVText.goal(CarsModel.schedule(g, nowMs: cars.minuteMs, zone: cars.zone), at: Date(timeIntervalSince1970: cars.minuteMs / 1000), zone: cars.zone)
        }.joined(separator: "\n")
    }

    private func form(_ car: Car) -> some View {
        let canEdit = cars.canEdit
        let choices = cars.sourceChoices(for: car)
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        // Only what changed goes to the box, so a rename never rewrites the
        // battery size.
        let newName = trimmed != car.name ? trimmed : nil
        let newWh = (kWh * 1000).rounded() != car.capacityWh.rounded() ? (kWh * 1000).rounded() : nil
        let newCharge = charge != CarCharge(car) ? charge : nil
        let valid = !trimmed.isEmpty && (newWh.map { CarSize.range.contains($0 / 1000) } ?? true)
        return Form {
            Section(L("Goal")) {
                Button { editingGoal = true } label: {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text(goalLine(car))
                            .foregroundStyle(Theme.ink)
                            .fixedSize(horizontal: false, vertical: true)
                        Spacer(minLength: 0)
                        if cars.canControl {
                            Image(systemName: "chevron.right")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(Theme.ink3)
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(!cars.canControl)
                .accessibilityHint(cars.canControl ? C("Change the goal") : "")
                .accessibilityIdentifier("car.settings.goal")
                // A goal from the cache or a read that failed is the box's
                // last word, dated, as the car view says it.
                if let note = cars.staleNote {
                    Text(note)
                        .font(.footnote)
                        .foregroundStyle(Theme.alarm)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityIdentifier("car.settings.stale")
                }
                if let save = cars.goalSave[car.id], !editingGoal {
                    Text(LoadpointsModel.goalText(save))
                        .font(.footnote)
                        .foregroundStyle({ if case .failed = save { return Theme.alarm }; return Theme.ink2 }())
                }
            }
            .listRowBackground(Theme.raised)
            Section(C("Name")) {
                TextField(C("Name"), text: $name)
                    .textInputAutocapitalization(.words)
                    .submitLabel(.done)
                    .disabled(!canEdit)
                    .accessibilityIdentifier("car.settings.name")
            }
            .listRowBackground(Theme.raised)
            Section(C("Battery size")) {
                CarSize(kWh: $kWh)
                    .disabled(!canEdit)
            }
            .listRowBackground(Theme.raised)
            Section {
                CarChargePicker(charge: $charge, current: CarCharge(car))
                    .disabled(!canEdit)
            }
            .listRowBackground(Theme.raised)
            if canEdit {
                Section {
                    Button(L("Save")) {
                        Task { await cars.update(car, name: newName, capacityWh: newWh, charge: newCharge) }
                    }
                    .disabled((newName == nil && newWh == nil && newCharge == nil) || !valid || cars.edit[car.id] == .saving)
                    .accessibilityIdentifier("car.settings.save")
                    if let edit = cars.edit[car.id] {
                        Text(CarsModel.editText(edit))
                            .font(.footnote)
                            .foregroundStyle(edit.isFailure ? Theme.alarm : Theme.ink2)
                    }
                }
                .listRowBackground(Theme.raised)
            }
            Section {
                ForEach(choices, id: \.self) { source in
                    Toggle(source, isOn: Binding(
                        get: { car.sources.contains(source) },
                        set: { on in
                            let next = on ? car.sources + [source] : car.sources.filter { $0 != source }
                            Task { await cars.update(car, sources: next) }
                        }
                    ))
                    .font(.body.monospaced())
                    .disabled(!canEdit || cars.edit[car.id] == .saving)
                }
                if choices.isEmpty {
                    Text(C("No source reports this car's level yet."))
                        .foregroundStyle(Theme.ink2)
                }
            } header: {
                Text(C("Level sources"))
            } footer: {
                if car.sources.isEmpty, !choices.isEmpty { Text(C("No source reports this car's level yet.")) }
            }
            .listRowBackground(Theme.raised)
            if canEdit {
                Section {
                    Button(C("Remove this car"), role: .destructive) { confirmingRemove = true }
                        .accessibilityIdentifier("car.settings.remove")
                }
                .listRowBackground(Theme.raised)
            }
        }
        .scrollContentBackground(.hidden)
        .sheet(isPresented: $editingGoal) {
            // A goal per weekday where the box keeps them, as on Charging.
            if cars.keepsGoals {
                GoalWeekSheet(cars: cars, car: car, zone: cars.zone)
            } else {
                GoalEditor(cars: cars, car: car, zone: cars.zone)
            }
        }
        .confirmationDialog(CarWords.format("Remove %@?", car.shownName), isPresented: $confirmingRemove, titleVisibility: .visible) {
            Button(C("Remove"), role: .destructive) {
                Task {
                    await cars.remove(car)
                    if cars.edit[car.id] == .removed { dismiss() }
                }
            }
        } message: {
            Text(C("FTW forgets the car and its goal. A session on it becomes a visitor's."))
        }
    }
}

/// A new car: a name, its battery and its charging power. The phone mints its id, the same on
/// every box its owner has.
struct AddCarView: View {
    let cars: CarsModel
    @State private var name = ""
    @State private var kWh: Double = 60
    @State private var charge = CarCharge.unset
    @State private var saving = false
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section(C("Name")) {
                    TextField(C("New car"), text: $name)
                        .textInputAutocapitalization(.words)
                        .accessibilityIdentifier("car.add.name")
                }
                .listRowBackground(Theme.raised)
                Section(C("Battery size")) {
                    CarSize(kWh: $kWh)
                }
                .listRowBackground(Theme.raised)
                Section {
                    CarChargePicker(charge: $charge)
                }
                .listRowBackground(Theme.raised)
                if case .failed(let why)? = cars.edit[CarsModel.newCarKey], !saving {
                    Section {
                        Text(why).foregroundStyle(Theme.alarm)
                    }
                    .listRowBackground(Theme.raised)
                }
            }
            .scrollContentBackground(.hidden)
            .background(Theme.ground)
            .navigationTitle(C("Add a car"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(C("Cancel")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    if saving {
                        ProgressView()
                    } else {
                        Button(C("Add")) {
                            Task {
                                saving = true
                                await cars.add(name: name, capacityWh: (kWh * 1000).rounded(), charge: charge)
                                saving = false
                                if cars.edit[CarsModel.newCarKey] == .saved { dismiss() }
                            }
                        }
                        .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || !CarSize.range.contains(kWh))
                        .accessibilityIdentifier("car.add.save")
                    }
                }
            }
        }
    }
}

/// The most the car's own charger takes. `current` is what the box holds,
/// which stays a choice when it is none of the usual ones.
struct CarChargePicker: View {
    @Binding var charge: CarCharge
    var current: CarCharge = .unset

    var body: some View {
        Picker(C("Charges at most"), selection: $charge) {
            ForEach(CarCharge.choices(current), id: \.self) { Text($0.label).tag($0) }
        }
        .pickerStyle(.menu)
        .tint(Theme.ink2)
        .accessibilityIdentifier("car.settings.charge")
    }
}

/// A battery's size in kWh with one decimal, as Core takes it: from 1 to
/// 300 kWh, so a small plug-in hybrid fits as well as a large truck.
struct CarSize: View {
    @Binding var kWh: Double
    static let range: ClosedRange<Double> = 1...300

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 6) {
            // The field is as wide as its figure, so the unit sits beside it.
            TextField(String(60), value: $kWh, format: .number.precision(.fractionLength(0...1)))
                .accessibilityLabel(C("Battery size"))
                .keyboardType(.decimalPad)
                .font(Theme.figure(22))
                .fixedSize()
                .accessibilityIdentifier("car.settings.kwh")
            Text(verbatim: "kWh")
                .font(.headline)
                .foregroundStyle(Theme.ink2)
            Spacer(minLength: 0)
            if !Self.range.contains(kWh) {
                Text(verbatim: "1–300")
                    .font(.footnote)
                    .foregroundStyle(Theme.alarm)
            }
        }
    }
}
