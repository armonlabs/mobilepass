//
//  AnalyticsService.swift
//  MobilePassSDK
//

import Foundation

/// Sends stored records one by one, since each of them needs its own headers from the app. A record
/// stays in the queue until the server accepts it or it gets too old.
class AnalyticsService {
    
    private static let maxAge: TimeInterval = 72 * 3600
    private static var isSending = false
    
    func sendAnalytics(request: RequestAnalyticsData) {
        DispatchQueue.main.async {
            // Order must not change while a record is being sent
            let limit = Date().addingTimeInterval(-AnalyticsService.maxAge)
            let queue = self.loadQueue().filter { AnalyticsService.isSending || $0.timestamp > limit }
            
            self.saveQueue(queue + [AnalyticsQueueItem(request: request)])
            
            if !AnalyticsService.isSending {
                AnalyticsService.isSending = true
                self.sendNext(index: 0)
            }
        }
    }
    
    private func sendNext(index: Int) {
        let queue = loadQueue()
        
        guard index < queue.count else {
            AnalyticsService.isSending = false
            return
        }
        
        let request = ServiceRequest(method: "POST", path: "/armon/analytics", body: BaseService.toJson(queue[index].request.dictionary))
        
        BaseService.shared.send(request, ignoreContent: true) { (result: Result<ResponseDefault?, RequestError>) in
            switch result {
            case .success:
                var current = self.loadQueue()
                
                if index < current.count {
                    current.remove(at: index)
                    self.saveQueue(current)
                }
                
                self.sendNext(index: index)
            case .failure(let error):
                if case .serverRejected = error.failure {
                    // Problem may be about this record only
                    self.sendNext(index: index + 1)
                } else {
                    // No connection or no credentials, the rest would fail as well
                    AnalyticsService.isSending = false
                }
            }
        }
    }
    
    private func loadQueue() -> [AnalyticsQueueItem] {
        guard let stored = try? StorageManager.shared.getValue(key: StorageKeys.ANALYTICS_QUEUE, secure: false), !stored.isEmpty else {
            return []
        }
        
        return (try? JSONUtil.shared.decodeJSONArray(jsonString: stored)) ?? []
    }
    
    private func saveQueue(_ queue: [AnalyticsQueueItem]) {
        do {
            _ = try StorageManager.shared.setValue(key: StorageKeys.ANALYTICS_QUEUE, value: JSONUtil.shared.encodeJSONArray(data: queue), secure: false)
        } catch {
            LogManager.shared.error(message: "Failed to save analytics queue: \(error)")
        }
    }
}
