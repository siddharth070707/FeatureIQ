package com.featureiq.rmi;

import com.featureiq.model.AggregatedAnomalyEvent;
import com.featureiq.model.AnalysisReport;
import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.BaselineComparison;
import com.featureiq.model.BaselineProfile;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.OperatingMode;
import com.featureiq.model.PipelineType;
import com.featureiq.model.SystemStatusSnapshot;
import com.featureiq.model.WaveformAnalysisRecord;
import com.featureiq.model.WaveformSampleFrame;
import com.featureiq.model.WindowAnalysisSummary;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;
import java.util.Map;

/**
 * Java RMI Remote Interface linking the FeatureIQ backend engine with the Swing dashboard and clients.
 */
public interface FeatureIQService extends Remote {

    String RMI_BIND_NAME = "FeatureIQService";

    SystemStatusSnapshot getStatus() throws RemoteException;

    List<WaveformAnalysisRecord> getRecentRecords(int limit) throws RemoteException;

    List<WaveformAnalysisRecord> queryDatabaseHistory(
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            String predictedLabel,
            int limit) throws RemoteException;

    List<AnomalyEvent> getPrioritizedAnomalies(int limit) throws RemoteException;

    List<AggregatedAnomalyEvent> getAggregatedAnomalies(int limit) throws RemoteException;

    Map<String, Integer> getLabelDistribution() throws RemoteException;

    double[] getCircularBufferSnapshot(int sampleCount) throws RemoteException;

    List<String> listAvailableDatasets(PipelineType pipelineType) throws RemoteException;

    List<String> listSerialPorts() throws RemoteException;

    List<String> listDiscoveredWifiDevices() throws RemoteException;

    boolean connectWifiDevice(String ipAddress, int port) throws RemoteException;

    void startRecordedReplay(OperatingMode mode, String datasetName) throws RemoteException;

    boolean startLiveAcquisition(String serialPortName) throws RemoteException;

    void stopAcquisition() throws RemoteException;

    WaveformAnalysisRecord processFrameSynchronously(WaveformSampleFrame frame) throws RemoteException;

    void setAnalysisWindowSeconds(int seconds) throws RemoteException;

    WindowAnalysisSummary getWindowSummary() throws RemoteException;

    BaselineProfile recordBaseline(String profileName, String notes) throws RemoteException;

    List<BaselineProfile> listBaselines() throws RemoteException;

    void setActiveBaseline(String profileId) throws RemoteException;

    BaselineComparison getActiveBaselineComparison() throws RemoteException;

    AnalysisReport generateAnalysisReportNow() throws RemoteException;

    List<AnalysisReport> getRecentAnalysisReports(int limit) throws RemoteException;

    String exportReportText(String reportId) throws RemoteException;

    String exportReportCsv(String reportId) throws RemoteException;

    void setBuzzerEnabled(boolean enabled) throws RemoteException;
}
